package app.egpt.android.net

import app.egpt.android.Reach
import app.egpt.android.data.Pairing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NodeBeingsTest {
    private fun node(id: String, role: String = "operator", name: String = "Node $id") =
        Pairing("https://$id.example.test", "fake-token", name, "1", "phone", role, id = id)

    private val nodes = listOf(node("a"), node("b"), node("c", "guest"))
    private val ada = Being("ada", "*", "Ada")
    private val reach = mapOf("a" to Reach(true, 100), "b" to Reach(false, 50))
    private val beings = mapOf("b" to listOf(ada))

    @Test fun pageNodeFirstThenAppOrder() {
        assertEquals(
            """[{"node":"b","name":"Node b","here":true,"up":false,"seen":50,"beings":[{"handle":"ada","name":"Ada","emoji":"*"}]},""" +
                """{"node":"a","name":"Node a","here":false,"up":true,"seen":100,"beings":[]},""" +
                """{"node":"c","name":"Node c","here":false,"up":null,"seen":0,"beings":[]}]""",
            NodeBeings.json("b", nodes, reach, beings)
        )
    }

    @Test fun guestUnknownOrUnidentifiedPageGetsNothing() {
        assertEquals("", NodeBeings.json("c", nodes, reach, beings))
        assertEquals("", NodeBeings.json("gone", nodes, reach, beings))
        assertEquals("", NodeBeings.json("n", listOf(node("n", "")), reach, beings))
        assertNull(NodeBeings.target("c", nodes, "a", "ada"))
    }

    @Test fun openingNeedsALinkedNodeAndAHandle() {
        assertEquals("c", NodeBeings.target("a", nodes, "c", "ada")?.id)
        assertNull(NodeBeings.target("a", nodes, "gone", "ada"))
        assertNull(NodeBeings.target("a", nodes, "b", " "))
    }

    @Test fun readingNeedsAnOperatorOnBothNodes() {
        assertEquals("b", NodeBeings.linked("a", nodes, "b")?.id)
        assertNull(NodeBeings.linked("a", nodes, "c"))
        assertNull(NodeBeings.linked("c", nodes, "a"))
        assertNull(NodeBeings.linked("a", nodes, "gone"))
    }

    @Test fun theListNodeIsHomeElseTheFirstOperatorOne() {
        val guest = node("g", "guest")
        assertEquals("b", NodeBeings.listNode(listOf(node("a"), node("b").copy(home = true)))?.id)
        assertEquals("a", NodeBeings.listNode(listOf(guest.copy(home = true), node("a"), node("b")))?.id)
        assertEquals("g", NodeBeings.listNode(listOf(node("h", "guest"), guest.copy(home = true)))?.id)
        assertNull(NodeBeings.listNode(emptyList()))
    }

    @Test fun seenMovingWhileUpIsNoChange() {
        val key = NodeBeings.changeKey(nodes, reach, beings)
        assertEquals(key, NodeBeings.changeKey(nodes, reach + ("a" to Reach(true, 999)), beings))
    }

    @Test fun whatThePageShowsIsAChange() {
        val key = NodeBeings.changeKey(nodes, reach, beings)
        assertNotEquals(key, NodeBeings.changeKey(nodes, reach + ("a" to Reach(false, 100)), beings))
        assertNotEquals(key, NodeBeings.changeKey(nodes, reach + ("b" to Reach(false, 60)), beings))
        assertNotEquals(key, NodeBeings.changeKey(nodes, reach, beings + ("a" to listOf(ada))))
        assertNotEquals(key, NodeBeings.changeKey(nodes.dropLast(1), reach, beings))
        assertNotEquals(key, NodeBeings.changeKey(listOf(node("a", "guest")) + nodes.drop(1), reach, beings))
    }

    @Test fun noStatusKeepsTheKnownBeings() {
        assertEquals(listOf(ada), NodeBeings.afterProbe(listOf(ada), null))
        val none = NodeStatus("n", "1", "", 0, emptyList(), emptyList(), emptyMap())
        assertEquals(emptyList<Being>(), NodeBeings.afterProbe(listOf(ada), none))
    }

    @Test fun keptBeingsRoundTrip() {
        val list = listOf(ada, Being("bo", "", ""))
        assertEquals(list, NodeBeings.decode(NodeBeings.encode(list)))
        assertEquals(listOf(Being("x", "", "two words")), NodeBeings.decode(NodeBeings.encode(listOf(Being("x", "", "two\twords")))))
        assertEquals(emptyList<Being>(), NodeBeings.decode(null))
        assertEquals(emptyList<Being>(), NodeBeings.decode(""))
    }
}
