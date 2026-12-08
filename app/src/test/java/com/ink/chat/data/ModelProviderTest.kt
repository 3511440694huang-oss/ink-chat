package com.ink.chat.data

import com.ink.chat.domain.model.ModelProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 供应商数据模型（0.9.7 契约 §1）。
 *
 * 重点：Base URL 规整（补 https / 去尾斜杠 / 只接受 http(s) + 合法 host），
 * 以及内置 DeepSeek 的能力位（isBuiltin / supportsReasoning）。
 */
class ModelProviderTest {

    // —— normalizeBaseUrl ——

    @Test
    fun `缺 scheme 补 https`() {
        assertEquals("https://api.example.com", ModelProvider.normalizeBaseUrl("api.example.com"))
    }

    @Test
    fun `去尾部斜杠`() {
        assertEquals(
            "https://api.example.com",
            ModelProvider.normalizeBaseUrl("https://api.example.com/"),
        )
        assertEquals(
            "https://api.example.com/v1",
            ModelProvider.normalizeBaseUrl("https://api.example.com/v1/"),
        )
        assertEquals(
            "https://api.example.com",
            ModelProvider.normalizeBaseUrl(" https://api.example.com/// "),
        )
    }

    @Test
    fun `保留路径与端口`() {
        assertEquals(
            "http://localhost:8080/v1",
            ModelProvider.normalizeBaseUrl("http://localhost:8080/v1/"),
        )
        assertEquals(
            "https://api.example.com/openai/v1",
            ModelProvider.normalizeBaseUrl("api.example.com/openai/v1"),
        )
        assertEquals(
            "http://[::1]:8000/v1",
            ModelProvider.normalizeBaseUrl("http://[::1]:8000/v1/"),
        )
    }

    @Test
    fun `非法输入返回 null`() {
        listOf(
            "",
            "   ",
            "ftp://api.example.com",
            "file:///tmp/models",
            "https://",
            "http://",
            "https:///v1",
            "https://api example.com",
            "https://api.example.com:abc",
            "https://api.example.com:0",
            "https://api.example.com:99999",
            "https://user:pass@api.example.com",
        ).forEach { raw ->
            assertNull("应拒绝：$raw", ModelProvider.normalizeBaseUrl(raw))
        }
    }

    @Test
    fun `已是规范形式时幂等`() {
        val normalized = ModelProvider.normalizeBaseUrl("https://api.deepseek.com")
        assertEquals("https://api.deepseek.com", normalized)
        assertEquals(normalized, ModelProvider.normalizeBaseUrl(normalized!!))
    }

    @Test
    fun `scheme 大小写归一`() {
        assertEquals(
            "https://api.example.com",
            ModelProvider.normalizeBaseUrl("HTTPS://api.example.com"),
        )
    }

    // —— builtin 默认值 ——

    @Test
    fun `内置供应商默认值`() {
        val p = ModelProvider.builtin(apiKeyEnc = "enc")
        assertEquals(ModelProvider.BUILTIN_ID, p.id)
        assertEquals("deepseek", p.id)
        assertEquals(ModelProvider.BUILTIN_NAME, p.name)
        assertEquals("DeepSeek 官方", p.name)
        assertEquals(ModelProvider.BUILTIN_BASE_URL, p.baseUrl)
        assertTrue(p.isBuiltin)
        assertTrue(p.supportsReasoning)
        assertEquals("enc", p.apiKeyEnc)
        assertTrue(p.hasKey)
        assertEquals(emptyList<String>(), p.models)
        assertEquals(0L, p.fetchedAt)
    }

    @Test
    fun `内置供应商可带模型缓存`() {
        val p = ModelProvider.builtin(
            apiKeyEnc = "",
            models = listOf("deepseek-flash", "deepseek-v4-pro"),
            fetchedAt = 123L,
        )
        assertFalse(p.hasKey)
        assertEquals(listOf("deepseek-flash", "deepseek-v4-pro"), p.models)
        assertEquals(123L, p.fetchedAt)
    }

    @Test
    fun `自定义供应商默认不声明思考能力`() {
        val p = ModelProvider(id = "p_1", name = "中转", baseUrl = "https://relay.example.com/v1")
        assertFalse(p.isBuiltin)
        assertFalse(p.supportsReasoning)
        assertFalse(p.hasKey)
        assertEquals(emptyList<String>(), p.models)
        assertEquals(0L, p.fetchedAt)
    }
    // —— OpenCode 网关（0.9.8）——

    @Test
    fun `OpenCode 根路径自动补全`() {
        assertEquals(
            "https://opencode.ai/zen/go/v1",
            ModelProvider.normalizeBaseUrl("https://opencode.ai/zen/go"),
        )
        assertEquals(
            "https://opencode.ai/zen/v1",
            ModelProvider.normalizeBaseUrl("https://opencode.ai/zen"),
        )
        assertEquals(
            "https://opencode.ai/inference/go/openai/v1",
            ModelProvider.normalizeBaseUrl("https://opencode.ai/inference/go"),
        )
        assertEquals(
            "https://opencode.ai/inference/openai/v1",
            ModelProvider.normalizeBaseUrl("https://opencode.ai/inference"),
        )
        // 已带完整版本段 / 误粘完整端点
        assertEquals(
            "https://opencode.ai/zen/go/v1",
            ModelProvider.normalizeBaseUrl("https://opencode.ai/zen/go/v1/chat/completions"),
        )
        assertEquals(
            "https://opencode.ai/inference/go/openai/v1",
            ModelProvider.normalizeBaseUrl("https://opencode.ai/inference/go/openai/v1/"),
        )
    }

    @Test
    fun `OpenCode 会话头只发给官方域名`() {
        val oc = ModelProvider(id = "p_oc", name = "OpenCode", baseUrl = "https://opencode.ai/zen/go/v1")
        assertTrue(oc.isOpenCode)
        val headers = oc.sessionHeaders("ink-chat-p_oc-conversation-7", "ink-chat/0.9.8")
        assertEquals("ink-chat-p_oc-conversation-7", headers["x-opencode-session"])
        assertEquals("ink-chat/0.9.8", headers["User-Agent"])

        val other = ModelProvider(id = "p_x", name = "中转", baseUrl = "https://relay.example.com/v1")
        assertFalse(other.isOpenCode)
        assertTrue(other.sessionHeaders("s", "ua").isEmpty())
    }

}
