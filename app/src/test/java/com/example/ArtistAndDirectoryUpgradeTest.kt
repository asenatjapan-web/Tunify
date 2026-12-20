package com.example

import com.example.data.firebase.SocialAndBroadcastRepository
import com.example.download.YouTubeSearchEngine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArtistAndDirectoryUpgradeTest {

    @Test
    fun maskEmailPreservesPrivacyAcrossStandardAndEdgeInputs() {
        assertEquals("ma***@gmail.com", SocialAndBroadcastRepository.maskEmail("Malek.User@Gmail.com"))
        assertEquals("a***@x.com", SocialAndBroadcastRepository.maskEmail("ab@x.com"))
        assertEquals("z***@tunify.app", SocialAndBroadcastRepository.maskEmail("  z@tunify.app "))
        assertEquals("", SocialAndBroadcastRepository.maskEmail(""))
        assertEquals("", SocialAndBroadcastRepository.maskEmail("   "))
        assertEquals("", SocialAndBroadcastRepository.maskEmail("not-an-email"))
        assertEquals("", SocialAndBroadcastRepository.maskEmail("@domain.com"))
        assertEquals("", SocialAndBroadcastRepository.maskEmail("user@"))
    }

    @Test
    fun parseInnerTubeChannelBrowseJsonKeepsChronologicalOriginalsAndFiltersShortsAndRemixes() {
        val sampleJson = """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [
                    {
                      "tabRenderer": {
                        "content": {
                          "richGridRenderer": {
                            "contents": [
                              {
                                "richItemRenderer": {
                                  "content": {
                                    "videoRenderer": {
                                      "videoId": "newest12345",
                                      "title": { "runs": [ { "text": "El Leila (Official Audio)" } ] },
                                      "lengthText": { "simpleText": "3:42" },
                                      "thumbnail": { "thumbnails": [ { "url": "//i.ytimg.com/vi/newest12345/hqdefault.jpg" } ] }
                                    }
                                  }
                                }
                              },
                              {
                                "richItemRenderer": {
                                  "content": {
                                    "gridVideoRenderer": {
                                      "videoId": "short123456",
                                      "title": { "simpleText": "Backstage Clip" },
                                      "lengthText": { "simpleText": "0:42" }
                                    }
                                  }
                                }
                              },
                              {
                                "richItemRenderer": {
                                  "content": {
                                    "videoRenderer": {
                                      "videoId": "reel1234567",
                                      "title": { "simpleText": "Reel Snippet" },
                                      "navigationEndpoint": { "reelWatchEndpoint": {} },
                                      "lengthText": { "simpleText": "1:30" }
                                    }
                                  }
                                }
                              },
                              {
                                "richItemRenderer": {
                                  "content": {
                                    "videoRenderer": {
                                      "videoId": "remix123456",
                                      "title": { "simpleText": "El Leila (DJ Remix Slowed)" },
                                      "lengthText": { "simpleText": "3:55" }
                                    }
                                  }
                                }
                              },
                              {
                                "richItemRenderer": {
                                  "content": {
                                    "videoRenderer": {
                                      "videoId": "fullmix1234",
                                      "title": { "simpleText": "Best Hits Full Album" },
                                      "lengthText": { "simpleText": "25:00" }
                                    }
                                  }
                                }
                              },
                              {
                                "richItemRenderer": {
                                  "content": {
                                    "gridVideoRenderer": {
                                      "videoId": "second12345",
                                      "title": { "simpleText": "Amr Diab - Nour El Ein" },
                                      "thumbnailOverlays": [
                                        {
                                          "thumbnailOverlayTimeStatusRenderer": {
                                            "style": "DEFAULT",
                                            "text": { "simpleText": "4:15" }
                                          }
                                        }
                                      ]
                                    }
                                  }
                                }
                              }
                            ]
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val engine = YouTubeSearchEngine()
        val parsed = engine.parseInnerTubeChannelBrowseJson(JSONObject(sampleJson), "Amr Diab")

        assertEquals(2, parsed.size)
        assertEquals("newest12345", parsed[0].id)
        assertEquals("second12345", parsed[1].id)
        assertTrue(parsed[0].thumbnailUrl.startsWith("https://"))
        assertFalse(parsed.any { it.id == "short123456" })
        assertFalse(parsed.any { it.id == "reel1234567" })
        assertFalse(parsed.any { it.id == "remix123456" })
        assertFalse(parsed.any { it.id == "fullmix1234" })
    }
}
