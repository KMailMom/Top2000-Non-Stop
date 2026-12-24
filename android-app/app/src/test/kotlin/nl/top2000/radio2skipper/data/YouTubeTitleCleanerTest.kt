package nl.top2000.radio2skipper.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File

class YouTubeTitleCleanerTest {
    private fun check(artist: String, title: String, expected: Pair<String, String>) =
        assertEquals(expected, YouTubeTitleCleaner.clean(artist, title))

    @Test
    fun cleansVideoTitles() {
        check("Queen Official", "Queen – Bohemian Rhapsody (Official Video Remastered)", "Queen" to "Bohemian Rhapsody")
        check("Eagles", "Hotel California (2013 Remaster)", "Eagles" to "Hotel California")
        check("AdeleVEVO", "Adele - Hello (Official Music Video)", "Adele" to "Hello")
        check("Coldplay - Topic", "Fix You", "Coldplay" to "Fix You")
    }

    @Test
    fun keepsRegularTitlesIntact() {
        check("Boudewijn de Groot", "Avond", "Boudewijn de Groot" to "Avond")
        check("The Rolling Stones", "(I Can't Get No) Satisfaction", "The Rolling Stones" to "(I Can't Get No) Satisfaction")
        check("U2", "With or Without You - Remastered", "U2" to "With or Without You - Remastered")
        check("The Buggles", "Video Killed the Radio Star", "The Buggles" to "Video Killed the Radio Star")
    }

    @Test
    fun cleanedVideoTitleMatchesTop2000History() {
        val history = File("src/main/assets/top2000_peaks.tsv").inputStream().use { Top2000HistoryRepository.loadFromStream(it) }
        val (artist, title) = YouTubeTitleCleaner.clean("Queen Official", "Queen – Bohemian Rhapsody (Official Video Remastered)")
        assertNotNull(history.lookup(artist, title))
    }
}
