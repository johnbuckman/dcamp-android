package com.decentespresso.dcamp.ui.trix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrixParserTest {
    private fun fig(n: Int) =
        """<figure data-trix-content-type="image" class="attachment attachment--content"><a href="https://x.test/$n.jpg">""" +
            """<img src="https://x.test/$n.jpg"><figcaption class="attachment__caption"></figcaption></a></figure>"""

    /** A Trix reply: text and three photos in ONE div (live reply 181224). */
    @Test fun textAndEveryPhotoInOneDivAllShow() {
        val blocks = TrixParser.parse("<div>It is getting time/date automatically.<br><br>${fig(1)}${fig(2)}${fig(3)}\n</div>")
        assertEquals(4, blocks.size)
        assertTrue((blocks[0] as TrixBlock.Paragraph).html.contains("automatically"))
        assertEquals(listOf("https://x.test/1.jpg", "https://x.test/2.jpg", "https://x.test/3.jpg"),
            blocks.drop(1).map { (it as TrixBlock.Image).url })
    }

    @Test fun textAfterAPhotoStaysInOrder() {
        val blocks = TrixParser.parse("<div>${fig(1)}<br>After the photo</div>")
        assertTrue(blocks[0] is TrixBlock.Image)
        assertTrue((blocks[1] as TrixBlock.Paragraph).html.contains("After the photo"))
    }

    @Test fun nestedDivDoesNotOrphanText() {
        val blocks = TrixParser.parse("<div><div>Inner</div>Outer tail</div><div>Next</div>")
        val texts = blocks.map { (it as TrixBlock.Paragraph).html }
        assertEquals(3, texts.size)
        assertTrue(texts[0].contains("Inner") && texts[1].contains("Outer tail") && texts[2].contains("Next"))
    }

    @Test fun looseTextBeforeABlockIsKept() {
        val blocks = TrixParser.parse("Hello there<br><br><div>Second</div>")
        assertEquals(2, blocks.size)
        assertTrue((blocks[0] as TrixBlock.Paragraph).html.contains("Hello there"))
    }

    @Test fun plainTextParagraphUnchanged() {
        val blocks = TrixParser.parse("<div>Just words</div>")
        assertEquals(listOf<TrixBlock>(TrixBlock.Paragraph("Just words")), blocks)
    }
}
