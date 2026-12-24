package one.shiroko.tamabox.client.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExploreQueryTest {
    @Test
    fun sendsSortQueryForBothOrders() {
        assertEquals("latest", buildExploreQuery("", "latest", 1)["sort"])
        assertEquals("oldest", buildExploreQuery("", "oldest", 1)["sort"])
        assertNull(buildExploreQuery("", "", 1)["sort"])
        assertNull(buildExploreQuery("", "unknown", 1)["sort"])
    }

    @Test
    fun trimsQueryAndOnlySendsNonDefaultPage() {
        val first = buildExploreQuery("  小狼  ", "latest", 1)
        assertEquals("小狼", first["q"])
        assertNull(first["page"])

        val third = buildExploreQuery("", "oldest", 3)
        assertEquals("3", third["page"])
        assertEquals("oldest", third["sort"])
    }

    @Test
    fun includesAggregateSelectorOnlyWhenProvided() {
        assertNull(buildExploreQuery("", "latest", 1)["include"])
        assertEquals("users", buildExploreQuery("", "latest", 2, "users")["include"])
        assertEquals("2", buildExploreQuery("", "latest", 2, "users")["page"])
    }
}
