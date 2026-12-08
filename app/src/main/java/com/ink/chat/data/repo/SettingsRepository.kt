package com.ink.chat.data.repo

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.ink.chat.data.datastore.AppSettings
import com.ink.chat.data.datastore.CryptoManager
import com.ink.chat.data.datastore.SettingsStore
import com.ink.chat.data.room.dao.ModelCacheDao
import com.ink.chat.data.room.entity.ModelCacheEntity
import com.ink.chat.domain.model.BalanceSnapshot
import com.ink.chat.domain.model.ModelProvider
import com.ink.chat.domain.model.ThinkLevel
import com.ink.chat.network.DeepSeekApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

/** 官方供应商未拉取模型时的兜底模型（与 AppSettings.model 默认值一致） */
private const val DEFAULT_BUILTIN_MODEL = "deepseek-flash"

/** 设置与账户（§4.3 repo 层）：ThinkLevel 映射、显示设置、余额缓存、模型列表缓存 */
class SettingsRepository(
    private val store: SettingsStore,
    private val api: DeepSeekApi,
    private val gson: Gson,
    private val modelCacheDao: ModelCacheDao,
) {

    val settings: Flow<AppSettings> = store.settings

    suspend fun current(): AppSettings = store.current()

    /** 解密后的明文 key（仅用于提示末四位；调用网络请用 store 内部解密路径） */
    suspend fun plainApiKey(): String? = store.plainApiKey()

    suspend fun setApiKey(plain: String) = store.setApiKey(plain)

    suspend fun setModel(model: String) = store.setModel(model)

    suspend fun setStream(v: Boolean) = store.setStream(v)

    suspend fun setWebSearch(v: Boolean) = store.setWebSearch(v)

    // —— 显示设置（M4 §2.1 D6）——
    suspend fun setFontScale(v: Float) = store.setFontScale(v)

    suspend fun setLineSpacing(v: String) = store.setLineSpacing(v)

    suspend fun setTheme(v: String) = store.setTheme(v)

    /** UI 四档 → (thinking_enabled, reasoning_effort) */
    suspend fun setThinkLevel(level: ThinkLevel) {
        when (level) {
            ThinkLevel.OFF -> store.setThinking(false, "low")
            else -> store.setThinking(true, level.effort ?: "low")
        }
    }

    fun thinkLevelOf(s: AppSettings): ThinkLevel = when {
        !s.thinkingEnabled -> ThinkLevel.OFF
        s.effort == "high" -> ThinkLevel.HIGH
        s.effort == "max" -> ThinkLevel.MAX
        else -> ThinkLevel.LOW
    }

    /** 刷新余额并缓存；失败返回 null */
    suspend fun refreshBalance(): BalanceSnapshot? {
        val key = store.plainApiKey() ?: return null
        val snap = api.queryBalance(key) ?: return null
        store.setBalance(gson.toJson(snap))
        return snap
    }

    suspend fun cachedBalance(): BalanceSnapshot? = runCatching {
        store.current().balanceJson
            .takeIf { it.isNotBlank() }
            ?.let { gson.fromJson(it, BalanceSnapshot::class.java) }
    }.getOrNull()

    /** 余额缓存流（DataStore → UI；任一页面刷新后全局可见） */
    fun balanceFlow(): Flow<BalanceSnapshot?> = store.settings.map { s ->
        runCatching {
            s.balanceJson.takeIf { it.isNotBlank() }?.let { gson.fromJson(it, BalanceSnapshot::class.java) }
        }.getOrNull()
    }

    // —— 模型供应商（0.9.7）——

    /** 供应商列表流：内置 DeepSeek + providersJson 自定义（内置模型取 models_cache） */
    fun providersFlow(): Flow<List<ModelProvider>> = store.settings.map { s -> allProviders(s) }

    /** 供应商列表快照（同 [providersFlow]） */
    suspend fun providers(): List<ModelProvider> = allProviders(store.current())

    /** 当前供应商；activeProviderId 失效时回退内置，不崩 */
    suspend fun activeProvider(): ModelProvider {
        val s = store.current()
        val list = allProviders(s)
        return list.firstOrNull { it.id == s.activeProviderId } ?: list.first()
    }

    suspend fun providerById(id: String): ModelProvider? =
        allProviders(store.current()).firstOrNull { it.id == id }

    /**
     * 新建（[id] = null，生成 "p_"+UUID）或编辑自定义供应商。
     * [plainKey]：null = 保留原密钥；"" = 清空；非空 = 加密替换。
     * name / baseUrl 非法抛 IllegalArgumentException；内置供应商不可经此编辑。
     */
    suspend fun saveProvider(
        id: String?,
        name: String,
        baseUrl: String,
        plainKey: String?,
        supportsReasoning: Boolean,
    ): ModelProvider {
        val s = store.current()
        val custom = parseCustomProviders(s.providersJson).toMutableList()
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) throw IllegalArgumentException("供应商名称不能为空。")
        val normalized = ModelProvider.normalizeBaseUrl(baseUrl)
            ?: throw IllegalArgumentException("Base URL 无效，需为 http(s) 地址。")
        if (id == ModelProvider.BUILTIN_ID) throw IllegalArgumentException("内置供应商不可编辑。")
        val index = if (id == null) -1 else custom.indexOfFirst { it.id == id }
        if (id != null && index < 0) throw IllegalArgumentException("供应商不存在。")
        val existing = custom.getOrNull(index)
        val apiKeyEnc = when {
            plainKey == null -> existing?.apiKeyEnc.orEmpty()
            else -> plainKey.trim().let { if (it.isEmpty()) "" else CryptoManager.encrypt(it) }
        }
        // 换了 Base URL 的模型 ID 不能沿用（不同端点的模型集合无关）——清空缓存，等重新拉取
        val sameEndpoint = existing != null && existing.baseUrl == normalized
        val provider = ModelProvider(
            id = id ?: ("p_" + UUID.randomUUID().toString()),
            name = trimmedName,
            baseUrl = normalized,
            apiKeyEnc = apiKeyEnc,
            isBuiltin = false,
            supportsReasoning = supportsReasoning,
            models = if (sameEndpoint) existing.models else emptyList(),
            fetchedAt = if (sameEndpoint) existing.fetchedAt else 0L,
        )
        if (index >= 0) custom[index] = provider else custom += provider
        store.setProviders(gson.toJson(custom))
        return provider
    }

    /** 删除自定义供应商；内置返回 false。若删的是当前供应商 → 切回 deepseek。 */
    suspend fun deleteProvider(id: String): Boolean {
        if (id == ModelProvider.BUILTIN_ID) return false
        val s = store.current()
        val custom = parseCustomProviders(s.providersJson).toMutableList()
        if (!custom.removeAll { it.id == id }) return false
        store.setProviders(gson.toJson(custom))
        // 切回内置；顺带把「已不属于任何供应商」的 model 换回官方缓存里的第一个
        if (s.activeProviderId == id) selectProvider(ModelProvider.BUILTIN_ID)
        return true
    }

    /** 切换当前供应商；存在且其缓存模型非空、当前 model 不在其中 → 自动选第一个。 */
    suspend fun selectProvider(id: String): Boolean {
        val s = store.current()
        val provider = allProviders(s).firstOrNull { it.id == id } ?: return false
        store.setActiveProvider(provider.id)
        val models = if (provider.isBuiltin) modelCacheDao.all().map { it.id } else provider.models
        when {
            // 内置且模型缓存还没拉过：若当前 model 是别家的（如删掉自定义供应商后回官方），
            // 发到官方端点只会 400 "model not found" → 落回官方默认模型
            models.isEmpty() -> if (provider.isBuiltin && !s.model.isOfficialModel()) {
                store.setModel(DEFAULT_BUILTIN_MODEL)
            }
            s.model !in models -> store.setModel(models.first())
        }
        return true
    }

    // —— 模型列表（M4 §2.1 D3：动态拉取 + 本地缓存）——

    /**
     * 刷新指定供应商模型列表并缓存；[providerId] = null 表示当前供应商。
     * 失败 / 无 Key → null；空列表不覆盖旧缓存（仍返回空列表）。
     */
    suspend fun refreshModels(providerId: String? = null): List<String>? {
        val s = store.current()
        val provider = allProviders(s).firstOrNull { it.id == (providerId ?: s.activeProviderId) }
            ?: return null
        val key = CryptoManager.decrypt(provider.apiKeyEnc)?.takeIf { it.isNotBlank() } ?: return null
        val list = api.listModels(
            apiKey = key,
            baseUrl = provider.baseUrl,
            filterDeepSeek = provider.isBuiltin,
        ) ?: return null
        if (list.isEmpty()) return list
        val now = System.currentTimeMillis()
        if (provider.isBuiltin) {
            // 官方模型列表是「当前可用集合」，先清再写，避免已下线 ID 永久残留
            modelCacheDao.clear()
            modelCacheDao.upsertAll(list.map { ModelCacheEntity(it, now) })
        } else {
            val custom = parseCustomProviders(s.providersJson).toMutableList()
            val index = custom.indexOfFirst { it.id == provider.id }
            if (index >= 0) {
                custom[index] = custom[index].copy(models = list, fetchedAt = now)
                store.setProviders(gson.toJson(custom))
            }
        }
        // 当前自定义供应商刚拉到模型、而设置里的 model 不属于它（常见：默认 deepseek-flash）
        // → 自动落到第一个，避免用户没点模型就直接发送 400
        if (provider.id == s.activeProviderId && !provider.isBuiltin && s.model !in list) {
            store.setModel(list.first())
        }
        return list
    }

    /** 官方模型命名口径：/models 过滤也是「ID 含 deepseek」（见 DeepSeekApi.listModels） */
    private fun String.isOfficialModel(): Boolean = contains("deepseek", ignoreCase = true)

    /** 指定供应商缓存模型（[providerId] = null 表示当前供应商；首次联网前可能为空） */
    suspend fun cachedModels(providerId: String? = null): List<String> {
        val s = store.current()
        val id = providerId ?: s.activeProviderId
        if (id == ModelProvider.BUILTIN_ID) return modelCacheDao.all().map { it.id }
        return parseCustomProviders(s.providersJson).firstOrNull { it.id == id }?.models.orEmpty()
    }

    /** 内置（Key 复用 apiKeyEnc，模型取 models_cache）+ 自定义（providersJson），坏条目自动跳过 */
    private suspend fun allProviders(s: AppSettings): List<ModelProvider> {
        val rows = modelCacheDao.all()
        val builtin = ModelProvider.builtin(
            apiKeyEnc = s.apiKeyEnc,
            models = rows.map { it.id },
            fetchedAt = rows.maxOfOrNull { it.fetchedAt } ?: 0L,
        )
        return listOf(builtin) + parseCustomProviders(s.providersJson)
    }

    /** providers_json 解析：只用 Gson，逐字段兜底；内置 id / 坏条目直接丢弃 */
    private fun parseCustomProviders(json: String): List<ModelProvider> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            JsonParser.parseString(json).asJsonArray.mapNotNull { element ->
                val o = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val id = o.stringOf("id").trim()
                if (id.isEmpty() || id == ModelProvider.BUILTIN_ID) return@mapNotNull null
                val baseUrl = ModelProvider.normalizeBaseUrl(o.stringOf("baseUrl"))
                    ?: return@mapNotNull null
                ModelProvider(
                    id = id,
                    name = o.stringOf("name").ifBlank { id },
                    baseUrl = baseUrl,
                    apiKeyEnc = o.stringOf("apiKeyEnc"),
                    isBuiltin = false,
                    supportsReasoning = o.get("supportsReasoning")
                        ?.takeIf { !it.isJsonNull }?.asBoolean ?: false,
                    models = o.getAsJsonArray("models")
                        ?.mapNotNull { m -> m.takeIf { it.isJsonPrimitive }?.asString }
                        ?.filter { it.isNotBlank() }
                        ?.distinct()
                        .orEmpty(),
                    fetchedAt = o.get("fetchedAt")?.takeIf { !it.isJsonNull }?.asLong ?: 0L,
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun JsonObject.stringOf(key: String): String =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

    // —— 模板短语（M5 §2.1 A13：常用提示词片段库）——

    /** 短语库流（DataStore JSON → List） */
    fun phrasesFlow(): Flow<List<String>> = store.settings.map { parseStringList(it.phrasesJson) }

    /** 追加一条短语（去首尾空白后存回） */
    suspend fun addPhrase(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val list = parseStringList(store.current().phrasesJson) + t
        store.setPhrases(gson.toJson(list))
    }

    /** 按索引删除一条短语 */
    suspend fun removePhrase(index: Int) {
        val list = parseStringList(store.current().phrasesJson).toMutableList()
        if (index in list.indices) {
            list.removeAt(index)
            store.setPhrases(gson.toJson(list))
        }
    }

    // —— 系统提示词与提示词模板（M5.7）——

    /** 系统提示词流（发送时注入 system 消息） */
    fun systemPromptFlow(): Flow<String> = store.settings.map { it.systemPrompt }

    /** 设置系统提示词（trim 后存；空串 = 关闭） */
    suspend fun setSystemPrompt(text: String) = store.setSystemPrompt(text.trim())

    /** 提示词模板库流 */
    fun promptsFlow(): Flow<List<String>> = store.settings.map { parseStringList(it.promptsJson) }

    /** 新增提示词模板 */
    suspend fun addPrompt(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val list = parseStringList(store.current().promptsJson) + t
        store.setPrompts(gson.toJson(list))
    }

    /** 删除提示词模板（按索引） */
    suspend fun removePrompt(index: Int) {
        val list = parseStringList(store.current().promptsJson).toMutableList()
        if (index in list.indices) {
            list.removeAt(index)
            store.setPrompts(gson.toJson(list))
        }
    }

    /** 应用模板：写为当前系统提示词 */
    suspend fun applyPrompt(text: String) = store.setSystemPrompt(text.trim())

    // —— 自定义字体（M5.7）——

    suspend fun setFontId(id: String) = store.setFontId(id)

    // —— 学习模式（M6.0）——

    /** 切换学习场景（"off" = 自由对话） */
    suspend fun setStudyMode(id: String) = store.setStudyMode(id)

    /** 当前学习场景 */
    fun studyModeOf(s: AppSettings): com.ink.chat.domain.model.StudyMode =
        com.ink.chat.domain.model.StudyMode.ofId(s.studyMode)

    /** 记录复盘时间 */
    suspend fun markReviewed(ts: Long = System.currentTimeMillis()) = store.setLastReviewAt(ts)

    private fun parseStringList(json: String): List<String> =
        if (json.isBlank()) emptyList()
        else runCatching {
            gson.fromJson(json, Array<String>::class.java)?.toList() ?: emptyList()
        }.getOrDefault(emptyList())
}