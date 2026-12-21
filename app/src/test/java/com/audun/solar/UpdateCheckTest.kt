package com.audun.solar

import com.audun.solar.update.Release
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    @Test fun newerVersions() {
        assertTrue(Release.isNewer("1.1", "1.0"))
        assertTrue(Release.isNewer("1.10", "1.9"))
        assertTrue(Release.isNewer("1.0.1", "1.0"))
        assertTrue(Release.isNewer("2", "1.9.9"))
        assertTrue(Release.isNewer("v1.1", "1.0"))
    }

    @Test fun sameOrOlderVersions() {
        assertFalse(Release.isNewer("1.0", "1.0"))
        assertFalse(Release.isNewer("1.0.0", "1.0"))
        assertFalse(Release.isNewer("1.9", "1.10"))
        assertFalse(Release.isNewer("0.9", "1.0"))
    }

    @Test fun unparsableVersions() {
        assertFalse(Release.isNewer("1.1-beta", "1.0"))
        assertFalse(Release.isNewer("", "1.0"))
        assertFalse(Release.isNewer("1.1", "dev"))
    }

    @Test fun parsesLatestRelease() {
        val json = JSONObject(
            """{"tag_name":"v1.0","draft":false,"prerelease":false,"assets":[
              {"name":"notes.txt","browser_download_url":"https://github.com/cepr/audun/releases/download/v1.0/notes.txt"},
              {"name":"audun-1.0.apk","browser_download_url":"https://github.com/cepr/audun/releases/download/v1.0/audun-1.0.apk"}]}""",
        )
        assertEquals(
            Release("1.0", "https://github.com/cepr/audun/releases/download/v1.0/audun-1.0.apk"),
            Release.parse(json),
        )
    }

    @Test fun ignoresReleaseWithoutApk() {
        val json = JSONObject("""{"tag_name":"v1.1","assets":[{"name":"src.zip","browser_download_url":"https://x/src.zip"}]}""")
        assertNull(Release.parse(json))
        assertNull(Release.parse(JSONObject("""{"tag_name":"v1.1"}""")))
    }

    @Test fun ignoresPrereleaseAndDraft() {
        val asset = """"assets":[{"name":"a.apk","browser_download_url":"https://x/a.apk"}]"""
        assertNull(Release.parse(JSONObject("""{"tag_name":"v1.1","prerelease":true,$asset}""")))
        assertNull(Release.parse(JSONObject("""{"tag_name":"v1.1","draft":true,$asset}""")))
    }

    @Test fun ignoresPlainHttpAsset() {
        val json = JSONObject("""{"tag_name":"v1.1","assets":[{"name":"a.apk","browser_download_url":"http://x/a.apk"}]}""")
        assertNull(Release.parse(json))
    }
}
