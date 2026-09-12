package hr.bozmund.symbiote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateCheckTest {
    private val json = """[
      {"tag_name":"build-c","draft":false,"body":"versionCode: 12\nversionName: 0.9.3\n\nBuilt from c","published_at":"p","assets":[{"id":3,"name":"symbiote-app-0.9.3-12-c.apk"}]},
      {"tag_name":"build-b","draft":false,"body":"versionCode: 11\nversionName: 0.9.2","assets":[{"id":2,"name":"symbiote-app-0.9.2-11-b.apk"}]},
      {"tag_name":"build-a","draft":false,"body":"Built from a. Side-load onto the phone.","assets":[{"id":1,"name":"symbiote-app-a.apk"}]},
      {"tag_name":"build-d","draft":true,"body":"versionCode: 99","assets":[{"id":4,"name":"symbiote-app-9-99-d.apk"}]}
    ]"""

    @Test
    fun releasesWithoutAVersionCodeAndDraftsAreIgnored() {
        val r = UpdateCheck.parseReleases(json)
        assertEquals(listOf(12L, 11L), r.map { it.versionCode })
        assertEquals("0.9.3", r[0].versionName)
        assertEquals(3L, r[0].assetId)
    }

    @Test
    fun onlyAStrictlyNewerBuildIsOffered() {
        val r = UpdateCheck.parseReleases(json)
        assertEquals(12L, UpdateCheck.pickUpdate(r, installed = 11)?.versionCode)
        assertEquals(12L, UpdateCheck.pickUpdate(r, installed = 10)?.versionCode)
        assertNull(UpdateCheck.pickUpdate(r, installed = 12))
        assertNull(UpdateCheck.pickUpdate(r, installed = 13))
    }

    @Test
    fun notesParsing() {
        assertEquals(7L, UpdateCheck.versionCodeFromNotes("versionCode: 7\nrest"))
        assertNull(UpdateCheck.versionCodeFromNotes("Built from abc"))
        assertNull(UpdateCheck.versionCodeFromNotes(null))
    }

    @Test
    fun downloadedApkMustBeThisAppAndNewer() {
        val pkg = "hr.bozmund.symbiote"
        assertNull(UpdateCheck.rejectApk(pkg, 12, pkg, installed = 11))
        assertNotNull(UpdateCheck.rejectApk(pkg, 11, pkg, installed = 11))
        assertNotNull(UpdateCheck.rejectApk(pkg, 9, pkg, installed = 11))
        assertNotNull(UpdateCheck.rejectApk("com.other", 99, pkg, installed = 11))
        assertNotNull(UpdateCheck.rejectApk(null, null, pkg, installed = 11))
    }
}
