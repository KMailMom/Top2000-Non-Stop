package nl.top2000.radio2skipper.sonos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SonosXmlParserTest {

    @Test
    fun singlePassUnescapePreservesDoubleEscapedResMD() {
        val soapResponse = """
            <s:Envelope><s:Body><u:BrowseResponse>
              <Result>&lt;DIDL-Lite xmlns:r=&quot;urn:schemas-rinconnetworks-com:metadata-1-0/&quot;&gt;&lt;item&gt;&lt;dc:title&gt;Bobo&amp;apos;s Basics&lt;/dc:title&gt;&lt;r:resMD&gt;&amp;lt;DIDL-Lite&amp;gt;&amp;lt;desc id=&amp;quot;cdudn&amp;quot;&amp;gt;SA_RINCON2311_X_#Svc2311-0-Token&amp;lt;/desc&amp;gt;&amp;lt;/DIDL-Lite&amp;gt;&lt;/r:resMD&gt;&lt;/item&gt;&lt;/DIDL-Lite&gt;</Result>
            </u:BrowseResponse></s:Body></s:Envelope>
        """.trimIndent()

        val didl = SonosController.extractXmlTagTextStatic(soapResponse, "Result")!!
        // After ONE pass of unescaping <Result>, <r:resMD> must be a tag whose text is STILL escaped (&lt;DIDL-Lite&gt;)
        assertTrue("Expected <r:resMD> tag in DIDL: $didl", didl.contains("<r:resMD>&lt;DIDL-Lite&gt;"))

        // Second pass (what XmlPullParser does when reading <r:resMD> text) yields the clean inner DIDL-Lite!
        val innerMeta = SonosController.extractXmlTagTextStatic(didl, "resMD")!!
        assertEquals(
            """<DIDL-Lite><desc id="cdudn">SA_RINCON2311_X_#Svc2311-0-Token</desc></DIDL-Lite>""",
            innerMeta,
        )
    }

    @Test
    fun extractsUpnpErrorCodeFromSoapFault() {
        val fault = """<s:Envelope><s:Body><s:Fault><detail><UPnPError><errorCode>714</errorCode></UPnPError></detail></s:Fault></s:Body></s:Envelope>"""
        assertEquals("714", SonosController.extractXmlTagTextStatic(fault, "errorCode"))
    }
}
