package com.beenm.bnm.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BnmRegistryTest {

    private data class Item(val id: String)

    @Test
    fun `orders by order then registration sequence`() {
        val registry = BnmRegistry<Item>("test") { it.id }
        registry.add("p1", Item("b"), order = 10)
        registry.add("p2", Item("a"), order = 5)
        registry.add("p3", Item("c"), order = 10)

        assertEquals(listOf("a", "b", "c"), registry.all().map { it.id })
    }

    @Test
    fun `removeByProvider removes only that provider contributions`() {
        val registry = BnmRegistry<Item>("test") { it.id }
        registry.add("p1", Item("a"))
        registry.add("p2", Item("b"))

        val removed = registry.removeByProvider("p1")

        assertEquals(1, removed)
        assertEquals(listOf("b"), registry.all().map { it.id })
        assertNull(registry.find("a"))
    }

    @Test
    fun `same key re-registration replaces keeping the newest`() {
        val registry = BnmRegistry<Item>("test") { it.id }
        registry.add("p1", Item("a"), order = 1)
        registry.add("p2", Item("a"), order = 2)

        assertEquals(1, registry.size())
        assertTrue(registry.entriesOf("p2").isNotEmpty())
    }
}
