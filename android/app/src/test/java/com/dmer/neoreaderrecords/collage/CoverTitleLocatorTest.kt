package com.dmer.neoreaderrecords.collage

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class CoverTitleLocatorTest {
    private fun line(text: String, x: Float, y: Float, w: Float, h: Float, model: Int = 0) =
        CoverTitleLocator.Line(text, CollageBox(x, y, x + w, y + h), model, 0)

    @Test fun adjacentEnglishEditionStaysWithTheMainTitleInsteadOfBecomingASeparateCrop() {
        val result = CoverTitleLocator.find("新世紀福音戰士 完全版", "貞本義行", 1120, 1600, listOf(
            line("COLLECTOR'S EDITION", 43f, 58f, 94f, 1033f),
            line("NEON GENESIS EVANGELION", 157f, 59f, 83f, 1231f),
            line("完全版新世紀福音戰士1", 273f, 48f, 31f, 503f),
            line("01", 192f, 1321f, 89f, 276f)
        ))
        assertTrue(result.cropped)
        assertTrue(result.box.left * 1120 <= 43)
        assertTrue(result.box.right * 1120 >= 240)
        assertTrue(result.box.bottom * 1600 >= 1290)
        assertTrue(result.box.width > 150f / 1120)
    }

    @Test fun translatedMetadataDoesNotPreventJapaneseTitleAndSplitVerticalEndFromBeingRetained() {
        val result = CoverTitleLocator.find("恋上换装娃娃", "福田晋一", 896, 1280, listOf(
            line("その着せ替え人形は", 794f, 95f, 50f, 460f, 1),
            line("恋をする", 790f, 560f, 58f, 210f, 0),
            line("福田晋一", 740f, 198f, 29f, 105f, 1)
        ))
        assertTrue(result.cropped)
        assertTrue(result.box.top * 1280 <= 95)
        assertTrue(result.box.bottom * 1280 >= 770)
        assertTrue(result.box.left * 896 > 700)
    }

    @Test fun publicityQuoteAndAuthorAreNotUsedWhenTheArtisticMainTitleWasNotDetected() {
        val result = CoverTitleLocator.find("崖山", "张明扬", 1000, 1600, listOf(
            line("《崖山》", 500f, 1350f, 320f, 80f), line("张明扬著", 80f, 1100f, 80f, 300f)
        ))
        assertFalse(result.cropped)
        assertEquals(CollageBox.FULL, result.box)
    }

    @Test fun multiLineChineseTitleIsKeptInsideTheCoverBounds() {
        val result = CoverTitleLocator.find("中国文学鉴赏辞典大系", "编纂中心", 900, 1200, listOf(
            line("中国文学", 20f, 20f, 400f, 90f), line("鉴赏辞典大系", 10f, 125f, 600f, 90f)
        ))
        assertTrue(result.cropped)
        assertTrue(result.box.bottom * 1200 >= 215)
        assertTrue(result.box.left >= 0 && result.box.right <= 1 && result.box.top >= 0 && result.box.bottom <= 1)
    }

    @Test fun splitWatermarkAndDomainCannotBecomeTheTitle() {
        val result = CoverTitleLocator.find("未知漫画书名", null, 1000, 1600, listOf(
            line("Kox", 50f, 900f, 400f, 180f), line("moe", 460f, 900f, 400f, 180f),
            line("scan.xyz", 30f, 30f, 600f, 120f)
        ))
        assertEquals(CoverTitleLocator.Result(CollageBox.FULL, false), result)
    }

    @Test fun similarlyProminentUnmatchedJapaneseAuthorAndTitleFallBackToTheFullCover() {
        val result = CoverTitleLocator.find("封面译名不同", null, 1000, 1600, listOf(
            line("かおる花は凛とさく", 50f, 120f, 600f, 100f, 1),
            line("三香見サカ", 500f, 1200f, 260f, 80f, 1)
        ))
        assertEquals(CoverTitleLocator.Result(CollageBox.FULL, false), result)
    }

    @Test fun authorWithRomajiOrOneHanVariantIsExcludedEvenWhenMetadataUsesKana() {
        val result = CoverTitleLocator.find("薰香花朵凜然綻放 - 卷09", "三香見サカ", 1000, 1600, listOf(
            line("三香見SAKA", 80f, 300f, 150f, 700f, 1),
            line("三香见サカ", 80f, 300f, 150f, 700f, 0)
        ))
        assertEquals(CoverTitleLocator.Result(CollageBox.FULL, false), result)
    }

    @Test fun smallerChineseContinuationBelowEnglishTitleIsNotCutOff() {
        val result = CoverTitleLocator.find("OpenAI Codex从入门到精通", null, 1000, 1600, listOf(
            line("OpenAI Codex", 50f, 40f, 850f, 140f),
            line("从入门到精通", 80f, 250f, 660f, 100f)
        ))
        assertTrue(result.cropped)
        assertTrue("Chinese continuation was clipped", result.box.bottom * 1600 >= 350)
    }

    @Test fun actualLeaf5Volume08OcrKeepsTheMainTitleInsteadOfItsAuthorColumn() {
        val json = javaClass.getResourceAsStream("/collage/author-credit-volume08.json")!!.bufferedReader().use { JSONObject(it.readText()) }
        val raw = json.getJSONArray("ocr")
        val lines = (0 until raw.length()).map { index ->
            val row = raw.getJSONObject(index)
            CoverTitleLocator.Line(row.getString("text"), CollageBox(row.getDouble("left").toFloat(), row.getDouble("top").toFloat(), row.getDouble("right").toFloat(), row.getDouble("bottom").toFloat()), row.getInt("model"), row.getInt("rotation"))
        }
        val width = json.getInt("width"); val height = json.getInt("height")
        val result = CoverTitleLocator.find(json.getString("title"), json.getString("author"), width, height, lines)
        assertTrue("Actual author column replaced the artistic main title", !result.cropped ||
            (result.box.left * width <= 200 && result.box.top * height <= 35 && result.box.right * width >= 525 && result.box.bottom * height >= 780))
    }

    @Test fun actualMissingCharactersVoicedKanaAndExtraDigitsDoNotMakeAuthorCandidates() {
        for (text in listOf("香見サガ", "落見サが", "盾見サカ", "111香見サカ", "香見SAKA")) {
            val result = CoverTitleLocator.find("薰香花朵凜然綻放 - 卷08", "三香見サカ", 722, 1080,
                listOf(line(text, 650f, 20f, 60f, 300f, 1)))
            assertFalse("Author leaked through: $text", result.cropped)
        }
    }

    @Test fun overlappingUnknownCreditIsRejectedUsingAnotherModelsAuthorRegion() {
        val result = CoverTitleLocator.find("封面译名不同", "三香見サカ", 1000, 1600, listOf(
            line("三香見サカ", 60f, 300f, 150f, 700f, 1),
            line("UNKNOWN CREDIT", 62f, 302f, 147f, 695f, 0),
            line("かおる花は凛とさく", 400f, 40f, 560f, 100f, 1)
        ))
        assertTrue(result.cropped)
        assertTrue(result.box.left > .3f && result.box.bottom < .2f)
    }

    @Test fun bracketedNationalityAndRomanizedAuthorAliasAreRecognized() {
        val result = CoverTitleLocator.find("薰香花朵凜然綻放", "［日］三香見サカ（Saka Mikami）", 1000, 1600,
            listOf(line("Saka Mikami", 50f, 500f, 850f, 200f)))
        assertFalse(result.cropped)
    }

    @Test fun exactBookTitleIsRetainedWhenItSharesTheAuthorsHanPrefix() {
        val result = CoverTitleLocator.find("三香見的故事", "三香見サカ", 1000, 1600,
            listOf(line("三香見的故事", 50f, 200f, 850f, 200f)))
        assertTrue(result.cropped)
    }

    @Test fun aDomainOutsideTheKnownWatermarksCannotBecomeTheBookTitle() {
        val result = CoverTitleLocator.find("未知艺术字", null, 1000, 1600,
            listOf(line("scan.example.org", 50f, 700f, 850f, 200f)))
        assertFalse(result.cropped)
    }

    @Test fun unreadableCoverFallsBackWithoutInventingTextOrCoordinates() {
        assertEquals(CoverTitleLocator.Result(CollageBox.FULL, false), CoverTitleLocator.find("未知艺术字", null, 200, 300, emptyList()))
    }
}
