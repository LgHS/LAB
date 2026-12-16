package be.lghs.lab.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GtfsRtTest {
    @Test
    fun parsesRealTecFeed() {
        val bytes = javaClass.getResource("/tec_trip_updates.pb")!!.readBytes()
        val trips = GtfsRt.parse(bytes)
        assertTrue("courses: ${trips.size}", trips.size > 1000)
        assertTrue(trips.all { it.tripId.isNotEmpty() && it.startDate.length == 8 })
        assertTrue(trips.any { t -> t.updates.any { it.third != null } })
    }

    /** Flux Belgian Mobility (16/12/2026, courses liégeoises) : identifiants préfixés "gt:tec:". */
    private val belgianMobility = javaClass.getResource("/tec_trip_updates_belgianmobility.pb")!!.readBytes()

    @Test
    fun stripsBelgianMobilityPrefix() {
        val trips = GtfsRt.parse(belgianMobility)
        assertEquals(120, trips.size)
        assertTrue(trips.none { ':' in it.tripId })
        assertTrue(trips.any { it.tripId == "57385752-X-2026-SC-R3-Mercredi-12" })
        assertTrue(trips.all { it.routeId.startsWith("gr:tec:") && it.startDate.length == 8 })
        assertTrue(trips.any { t -> t.updates.any { it.third != null } })
    }

    @Test
    fun decodesOnlyKeptTrips() {
        val trips = GtfsRt.parse(belgianMobility) { it.startsWith("57385752-") }
        assertEquals(listOf("57385752-X-2026-SC-R3-Mercredi-12"), trips.map { it.tripId })
        assertTrue(trips.single().updates.isNotEmpty())
    }

    @Test
    fun errorMessageHidesQuery() {
        val e = HttpStatusException(400, "https://example.org/trips?key=secret")
        assertEquals("HTTP 400 https://example.org/trips", e.message)
    }
}
