package com.beenm.bnm.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B8 的内核机制：Provider 清单、只读查询、Schema 校验和撤销。
 * 具体 provider 属于插件，这里只锁"宿主必须保证的共同语义"。
 */
class BnmInspectRegistryTest {

    @Test
    fun `provider directory exposes host platform and method schemas`() {
        val input = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject().put("name", JSONObject().put("type", "string")))
            .put("required", JSONArray().put("name"))
            .put("additionalProperties", false)
        val output = BnmInspectRegistry.emptyObjectSchema()
        val registry = BnmInspectRegistry {
            listOf(
                BnmInspectProviderContribution(
                    id = "Demo",
                    description = "demo provider",
                    methods = listOf(
                        BnmInspectMethodContribution(
                            name = "listDemo",
                            description = "list demo data",
                            inputSchema = input,
                            outputSchema = output
                        ) { JSONObject() }
                    )
                )
            )
        }

        val providers = registry.list()
        assertEquals(1, providers.length())
        val provider = providers.getJSONObject(0)
        assertEquals("host", provider.getString("platform"))
        assertEquals("Demo", provider.getString("id"))
        assertEquals("demo provider", provider.getString("description"))
        val method = provider.getJSONArray("methods").getJSONObject(0)
        assertEquals("listDemo", method.getString("name"))
        assertEquals("list demo data", method.getString("description"))
        assertEquals("object", method.getJSONObject("inputSchema").getString("type"))
        assertFalse(method.getJSONObject("inputSchema").getBoolean("additionalProperties"))
        assertEquals("object", method.getJSONObject("outputSchema").getString("type"))
    }

    @Test
    fun `unknown platform provider and method fail explicitly`() {
        val registry = registryWithEchoingMethod()

        failure { registry.query("client", "Demo", "echo") }
            .also { assertTrue(it.message.orEmpty().contains("Client inspect provider")) }
        failure { registry.query("server", "Demo", "echo") }
            .also { assertTrue(it.message.orEmpty().contains("未知 inspect platform")) }
        failure { registry.query("host", "Missing", "echo") }
            .also { assertTrue(it.message.orEmpty().contains("未注册")) }
        failure { registry.query("host", "Demo", "missing") }
            .also { assertTrue(it.message.orEmpty().contains("没有 method")) }
    }

    @Test
    fun `host and client can expose the same provider id and are routed independently`() {
        val registry = BnmInspectRegistry(
            hostProviderSource = { listOf(providerWithEcho("echo", marker = "host-value")) },
            clientProviderSource = { listOf(providerWithEcho("echo", marker = "client-value")) }
        )

        val providers = registry.providers()
        assertEquals(2, providers.size)
        assertEquals("host", providers[0].getString("platform"))
        assertEquals("client", providers[1].getString("platform"))

        val host = registry.query("host", "Demo", "echo") as JSONObject
        val client = registry.query("client", "Demo", "echo") as JSONObject
        assertEquals("host-value", host.getString("marker"))
        assertEquals("client-value", client.getString("marker"))
        assertEquals("host", registry.provider("host", "Demo")?.getString("platform"))
        assertEquals("client", registry.provider("client", "Demo")?.getString("platform"))
    }

    @Test
    fun `client provider is removed independently from the host provider`() {
        val hostContributions = BnmRegistry<BnmInspectProviderContribution>("inspect.providers") { it.id }
        val clientContributions = BnmRegistry<BnmInspectProviderContribution>("inspect.client.providers") { it.id }
        val registry = BnmInspectRegistry(
            hostProviderSource = { hostContributions.all() },
            clientProviderSource = { clientContributions.all() }
        )
        hostContributions.add("plugin.host", providerWithEcho("echo", marker = "host-value"))
        clientContributions.add("plugin.client", providerWithEcho("echo", marker = "client-value"))

        assertEquals(1, clientContributions.removeByProvider("plugin.client"))
        assertEquals(1, registry.list().length())
        assertEquals("host", registry.providers().single().getString("platform"))
        failure { registry.query("client", "Demo", "echo") }
            .also { assertTrue(it.message.orEmpty().contains("Client inspect provider")) }
        assertNotNull(registry.query("host", "Demo", "echo"))
    }

    @Test
    fun `input schema checks required type enum and additional properties`() {
        val registry = registryWithContractMethod()

        val valid = registry.query(
            "host",
            "Demo",
            "validate",
            JSONObject().put("name", "abc").put("mode", "fast")
        ) as JSONObject
        assertEquals("abc", valid.getJSONObject("data").getString("name"))

        failure { registry.query("host", "Demo", "validate", JSONObject()) }
            .also { assertTrue(it.message.orEmpty().contains("缺少必填字段 name")) }
        failure {
            registry.query("host", "Demo", "validate", JSONObject().put("name", 42))
        }.also { assertTrue(it.message.orEmpty().contains("类型应为 string")) }
        failure {
            registry.query("host", "Demo", "validate", JSONObject().put("name", "abc").put("mode", "slow"))
        }.also { assertTrue(it.message.orEmpty().contains("enum")) }
        failure {
            registry.query(
                "host",
                "Demo",
                "validate",
                JSONObject().put("name", "abc").put("extra", true)
            )
        }.also { assertTrue(it.message.orEmpty().contains("不允许字段 extra")) }
    }

    @Test
    fun `output schema is validated after the query returns`() {
        val registry = BnmInspectRegistry {
            listOf(
                BnmInspectProviderContribution(
                    id = "Demo",
                    description = "demo",
                    methods = listOf(
                        BnmInspectMethodContribution(
                            name = "badOutput",
                            description = "returns the wrong shape",
                            inputSchema = BnmInspectRegistry.emptyObjectSchema(),
                            outputSchema = JSONObject()
                                .put("type", "object")
                                .put(
                                    "properties",
                                    JSONObject().put("ok", JSONObject().put("type", "boolean"))
                                )
                                .put("required", JSONArray().put("ok"))
                                .put("additionalProperties", false)
                        ) { JSONObject().put("ok", "yes") }
                    )
                )
            )
        }

        failure { registry.query("host", "Demo", "badOutput") }
            .also { assertTrue(it.message.orEmpty().contains("output.ok")) }
    }

    @Test
    fun `explicit null survives normalization and remains distinguishable from absence`() {
        val registry = BnmInspectRegistry {
            listOf(
                BnmInspectProviderContribution(
                    id = "Demo",
                    description = "demo",
                    methods = listOf(
                        BnmInspectMethodContribution(
                            name = "echo",
                            description = "echo input",
                            inputSchema = JSONObject()
                                .put("type", "object")
                                .put(
                                    "properties",
                                    JSONObject().put(
                                        "note",
                                        JSONObject().put("type", JSONArray().put("string").put("null"))
                                    )
                                )
                                .put("additionalProperties", false)
                        ) { input -> input }
                    )
                )
            )
        }

        val result = registry.query(
            "host",
            "Demo",
            "echo",
            JSONObject().put("note", JSONObject.NULL)
        ) as JSONObject
        assertTrue(result.has("note"))
        assertTrue(result.isNull("note"))

        val mapResult = registry.query("host", "Demo", "echo", mapOf("note" to null)) as JSONObject
        assertTrue(mapResult.has("note"))
        assertTrue(mapResult.isNull("note"))
    }

    @Test
    fun `removing the provider contribution removes it from the directory and queries`() {
        val contributions = BnmRegistry<BnmInspectProviderContribution>("inspect.providers") { it.id }
        val registry = BnmInspectRegistry { contributions.all() }
        contributions.add("plugin.demo", providerWithEcho("echo"))

        assertNotNull(registry.provider("Demo"))
        assertEquals(1, contributions.removeByProvider("plugin.demo"))

        assertNull(registry.provider("Demo"))
        assertEquals(0, registry.list().length())
        failure { registry.query("host", "Demo", "echo") }
            .also { assertTrue(it.message.orEmpty().contains("未注册")) }
    }

    private fun registryWithEchoingMethod(): BnmInspectRegistry {
        val provider = providerWithEcho("echo")
        return BnmInspectRegistry { listOf(provider) }
    }

    private fun registryWithContractMethod(): BnmInspectRegistry {
        val provider = BnmInspectProviderContribution(
            id = "Demo",
            description = "demo",
            methods = listOf(
                BnmInspectMethodContribution(
                    name = "validate",
                    description = "validate input",
                    inputSchema = JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject()
                                .put("name", JSONObject().put("type", "string"))
                                .put(
                                    "mode",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("enum", JSONArray().put("fast").put("safe"))
                                )
                        )
                        .put("required", JSONArray().put("name"))
                        .put("additionalProperties", false)
                ) { input ->
                    JSONObject().put("data", input)
                }
            )
        )
        return BnmInspectRegistry { listOf(provider) }
    }

    private fun providerWithEcho(methodName: String, marker: String = "echo") = BnmInspectProviderContribution(
        id = "Demo",
        description = "demo",
        methods = listOf(
            BnmInspectMethodContribution(
                name = methodName,
                description = "echo input",
                inputSchema = BnmInspectRegistry.emptyObjectSchema()
            ) { input ->
                JSONObject().put("marker", marker).put("input", input)
            }
        )
    )

    private fun failure(block: () -> Unit): Throwable = try {
        block()
        throw AssertionError("expected failure")
    } catch (error: Throwable) {
        if (error is AssertionError && error.message == "expected failure") throw error
        error
    }
}
