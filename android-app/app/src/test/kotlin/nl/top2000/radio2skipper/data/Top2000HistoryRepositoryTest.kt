package nl.top2000.radio2skipper.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Top2000HistoryRepositoryTest {

    @Test
    fun loadsOfficialTop2000PeaksAndMatchesSpotifyVariants() {
        val asset = File("src/main/assets/top2000_peaks.tsv")
        assertTrue("top2000_peaks.tsv must exist", asset.exists())

        val repo = asset.inputStream().use { Top2000HistoryRepository.loadFromStream(it) }
        assertTrue("Expected > 4500 songs, got ${repo.size}", repo.size > 4500)

        val queen = repo.lookup("Queen", "Bohemian Rhapsody - Remastered 2011")
        assertNotNull("Queen should match with Remastered suffix", queen)
        assertEquals(1, queen!!.bestPosition)

        val toto = repo.lookup("TOTO", "Africa (Single Version)")
        assertNotNull("Toto should match case-insensitively with parens", toto)
        assertEquals(8, toto!!.bestPosition)

        val bzn = repo.lookup("BZN", "Mon Amour")
        assertNotNull("Disappeared Top 2000 song BZN - Mon Amour should match", bzn)
        assertEquals(317, bzn!!.bestPosition)
        assertTrue("Expected BZN lastYear < 2026, got ${bzn.lastYear}", bzn.lastYear < 2026)

        val earring = repo.lookup("Golden Earring", "Radar Love - 2010 Remaster")
        assertNotNull("Golden Earring should match with dash suffix", earring)
        assertEquals(6, earring!!.bestPosition)
    }
}
