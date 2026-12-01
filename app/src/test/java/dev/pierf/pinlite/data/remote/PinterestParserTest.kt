package dev.pierf.pinlite.data.remote

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PinterestParserTest {

    private val parser = PinterestParser(
        Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
        },
    )

    @Test
    fun parseSearchResponseFiltersAdsVideosAndIdeaPins() {
        val payload = """
            {
              "resource_response": {
                "bookmark": "cursor-page-2",
                "data": {
                  "results": [
                    {
                      "id": "1001",
                      "grid_title": "Interni nordici",
                      "link": "https://example.com/nordic",
                      "images": {
                        "474x": { "url": "https://i.pinimg.com/474x/1001.jpg", "width": 474, "height": 711 },
                        "orig": { "url": "https://i.pinimg.com/originals/1001.jpg", "width": 1200, "height": 1800 }
                      }
                    },
                    {
                      "id": "1002",
                      "is_promoted": true,
                      "title": "Annuncio sponsorizzato",
                      "images": {
                        "474x": { "url": "https://i.pinimg.com/474x/1002.jpg", "width": 474, "height": 600 },
                        "orig": { "url": "https://i.pinimg.com/originals/1002.jpg", "width": 1000, "height": 1265 }
                      }
                    },
                    {
                      "id": "1003",
                      "promoter": { "id": "p1" },
                      "title": "Promoter implicito",
                      "images": {
                        "orig": { "url": "https://i.pinimg.com/originals/1003.jpg", "width": 800, "height": 800 }
                      }
                    },
                    {
                      "id": "1004",
                      "is_video": true,
                      "videos": { "video_list": { "V_720P": { "url": "https://v.pinimg.com/1004.mp4" } } },
                      "images": {
                        "orig": { "url": "https://i.pinimg.com/originals/1004.jpg", "width": 720, "height": 1280 }
                      }
                    },
                    {
                      "id": "1005",
                      "story_pin_data": {
                        "total_video_duration": 5000,
                        "pages": [{ "blocks": [{ "type": "story_pin_video_block" }] }]
                      },
                      "images": {
                        "orig": { "url": "https://i.pinimg.com/originals/1005.jpg", "width": 1080, "height": 1920 }
                      }
                    },
                    {
                      "id": "e1_static_story",
                      "title": "Static Story Pin",
                      "story_pin_data": {
                        "total_video_duration": 0,
                        "pages": [{ "blocks": [{ "type": "story_pin_image_block" }] }]
                      },
                      "images": {
                        "orig": { "url": "https://i.pinimg.com/originals/1005b.jpg", "width": 1080, "height": 1440 }
                      }
                    },
                    {
                      "id": "1006",
                      "description": "Solo descrizione e orig",
                      "images": {
                        "orig": { "url": "https://i.pinimg.com/originals/1006.jpg", "width": 1000, "height": 1500 }
                      }
                    },
                    null
                  ]
                }
              }
            }
        """.trimIndent()

        val result = parser.parseSearchResponse(payload)
        assertTrue(result is PinterestResult.Success)
        val page = (result as PinterestResult.Success).data

        assertEquals(3, page.pins.size)
        assertEquals(8, page.rawResultCount)
        assertEquals(5, page.filteredOutCount)
        assertEquals("cursor-page-2", page.nextBookmark)

        val first = page.pins[0]
        assertEquals("1001", first.id)
        assertEquals("Interni nordici", first.title)
        assertEquals("https://i.pinimg.com/474x/1001.jpg", first.thumbnailUrl)
        assertEquals("https://i.pinimg.com/originals/1001.jpg", first.originalImageUrl)
        assertEquals(474, first.width)
        assertEquals(711, first.height)
        assertEquals("https://example.com/nordic", first.sourceUrl)

        val staticStory = page.pins[1]
        assertEquals("e1_static_story", staticStory.id)

        val third = page.pins[2]
        assertEquals("1006", third.id)
        assertEquals("Solo descrizione e orig", third.title)
        assertEquals("https://i.pinimg.com/originals/1006.jpg", third.thumbnailUrl)
    }

    @Test
    fun parseRelatedResponseNormalizesEndBookmarkAndArrayData() {
        val payload = """
            {
              "resource_response": {
                "bookmark": "-end-",
                "data": [
                  {
                    "id": "999",
                    "title": "Pin correlato",
                    "images": {
                      "orig": { "url": "https://i.pinimg.com/originals/999.jpg", "width": 900, "height": 1200 }
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        val result = parser.parseRelatedResponse(payload)
        assertTrue(result is PinterestResult.Success)
        val page = (result as PinterestResult.Success).data
        assertEquals(1, page.pins.size)
        assertNull(page.nextBookmark)
    }

    @Test
    fun parsePinDetailAndExtractIdFromUrl() {
        val payload = """
            {
              "resource_response": {
                "data": {
                  "id": "778899",
                  "title": "Poster tipografico",
                  "images": {
                    "474x": { "url": "https://i.pinimg.com/474x/778899.jpg", "width": 474, "height": 670 },
                    "orig": { "url": "https://i.pinimg.com/originals/778899.jpg", "width": 1400, "height": 1980 }
                  }
                }
              }
            }
        """.trimIndent()

        val result = parser.parsePinDetailResponse(payload)
        assertTrue(result is PinterestResult.Success)
        assertEquals("778899", (result as PinterestResult.Success).data.id)
        assertEquals("445566", parser.extractPinIdFromUrl("https://www.pinterest.com/pin/445566/?mt=login"))
        assertEquals("e1_AfqPShzAFb_4R1r", parser.extractPinIdFromUrl("https://www.pinterest.com/pin/e1_AfqPShzAFb_4R1r/"))
        assertNull(parser.extractPinIdFromUrl("https://pin.it/AbCdEf"))
    }

    @Test
    fun parseSearchResponseDetectsVpnUnauthEmptyResultAsAuthRequired() {
        val payload = """
            {
              "resource_response": {
                "http_status": 200,
                "data": { "results": [] }
              },
              "client_context": {
                "is_authenticated": false,
                "is_vpn": true,
                "is_unauth_botspam_asn": true
              }
            }
        """.trimIndent()

        val result = parser.parseSearchResponse(payload)
        assertTrue(result is PinterestResult.Failure && result.error is PinterestError.AuthRequired)
    }
}
