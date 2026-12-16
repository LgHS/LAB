package be.lghs.lab.data

import org.junit.Assert.assertEquals
import org.junit.Test

class NukiWebTest {
    private val porte = 0x4_4592_B96CL // smartlockId Nuki Web de « HS Rue »
    private val sas = 0x4_2F1F_EA64L

    private fun entry(id: String, action: Int, name: String, authId: String?, date: String, lock: Long = porte, trigger: Int = 0) =
        """{"id":"$id","smartlockId":$lock,"action":$action,"name":"$name",""" +
            (if (authId != null) """"authId":"$authId",""" else "") + """"date":"$date","trigger":$trigger}"""

    /** Extrait du journal du 16/12 (noms changés). */
    private val log = "[" + listOf(
        entry("a", 2, "Alice", "x1", "2026-12-16T18:22:32.000Z"), // verrouillage
        entry("b", 3, "Alice", "x1", "2026-12-16T18:21:20.000Z"), // ouverture
        entry("c", 2, "", null, "2026-12-16T18:18:52.000Z"), // verrouillage auto
        entry("d", 241, "Door Sensor", null, "2026-12-16T18:18:43.000Z"),
        entry("e", 3, "Bob D. ", "x2", "2026-12-16T18:11:21.000Z", trigger = 255), // clavier
        entry("f", 1, "", null, "2026-12-16T18:05:59.000Z", trigger = 2), // bouton de la serrure
        entry("h", 1, "Dan", "x4", "2026-12-16T17:50:00.000Z", trigger = 1), // manuelle
        entry("g", 3, "Carol", "x3", "2026-12-16T18:00:00.000Z", lock = sas),
    ).joinToString(",") + "]"

    @Test
    fun keepsNamedOpeningsOfFrontDoor() {
        val openings = NukiWebRepository.parse(log, nukiId = 1167243628L)
        assertEquals(listOf("Alice", "Bob D."), openings.map { it.name })
        assertEquals(1797445280L, openings.first().epochSec) // 2026-12-16 18:21:20 UTC
    }

    @Test
    fun announcesOnceAndNotBeforeStart() {
        val start = 1797445300L
        val d = WelcomeDetector(startedAtSec = start)
        val alice = DoorOpening("b", "Alice", start - 20) // avant le démarrage de l'app
        val bob = DoorOpening("e", "Bob", start + 5)
        assertEquals(listOf(bob), d.newOpenings(listOf(bob, alice), start + 10))
        assertEquals(emptyList<DoorOpening>(), d.newOpenings(listOf(bob, alice), start + 20))
    }

    @Test
    fun tooLateIsNotAnnounced() {
        val d = WelcomeDetector(startedAtSec = 0, maxAgeSec = 180)
        assertEquals(emptyList<DoorOpening>(), d.newOpenings(listOf(DoorOpening("z", "Zoé", 700)), 1000))
    }
}
