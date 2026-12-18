package com.keevault.flutter_autofill_service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FlutterAutofillServiceExclusionTest {

    private val own = "com.consumer.app"

    @Test
    fun consumersOwnPackageIsExcludedAutomatically() {
        assertTrue(own in buildExcludedPackages(own, null))
    }

    @Test
    fun otherConsumersAreNotExcludedByAHardCodedPackage() {
        assertFalse("com.keevault.keevault" in buildExcludedPackages(own, null))
    }

    @Test
    fun builtInSystemPackagesAreExcluded() {
        val excluded = buildExcludedPackages(own, null)
        assertTrue(excluded.containsAll(listOf("android", "com.android.settings", "com.oneplus.applocker")))
    }

    @Test
    fun consumerMetaDataExtendsTheList() {
        val excluded = buildExcludedPackages(own, " com.applock.one, com.applock.two ,,")
        assertTrue("com.applock.one" in excluded)
        assertTrue("com.applock.two" in excluded)
        assertFalse("" in excluded)
        assertTrue(own in excluded)
    }

    @Test
    fun requestFromAnyExcludedSourceIsExcluded() {
        val excluded = buildExcludedPackages(own, null)
        assertTrue(isExcluded(own, emptySet(), emptySet(), excluded))
        assertTrue(isExcluded(null, setOf("com.android.settings"), emptySet(), excluded))
        assertTrue(isExcluded(null, emptySet(), setOf("com.oneplus.applocker"), excluded))
        assertFalse(isExcluded("com.other", setOf("com.other"), setOf("com.other"), excluded))
        assertFalse(isExcluded(null, emptySet(), emptySet(), excluded))
    }

    @Test
    fun exclusionIsCheckedBeforeTheSaveOnlyResponse() {
        val source = File("src/main/kotlin/com/keevault/flutter_autofill_service/FlutterAutofillService.kt").readText()
        val onFill = source.substring(source.indexOf("override fun onFillRequest"))
        val firstResponse = onFill.indexOf("callback.onSuccess(response)")
        for (check in listOf("isExcluded(parser, excludedPackages)", "isExcludedWebOrigin(parser.claimedHosts, excludedWebDomains)")) {
            val exclusion = onFill.indexOf(check)
            assertTrue(check, exclusion in 0 until firstResponse)
            assertTrue(check, exclusion < onFill.indexOf("createSaveInfo("))
        }
    }

    @Test
    fun noWebDomainsAreExcludedByDefault() {
        assertTrue(buildExcludedWebDomains(null).isEmpty())
        assertFalse(isExcludedWebOrigin(setOf("example.com"), buildExcludedWebDomains(null)))
        assertFalse(isExcludedWebOrigin(emptySet(), buildExcludedWebDomains(null)))
    }

    @Test
    fun consumerWebDomainsAreNormalised() {
        assertEquals(
            setOf("app.example.com", "example.org"),
            buildExcludedWebDomains(" App.Example.com , example.org.,,")
        )
    }

    @Test
    fun webDomainsMatchExactlyIgnoringCasePortAndTrailingDot() {
        val excluded = buildExcludedWebDomains("app.example.com,example.org")
        assertTrue(isExcludedWebOrigin(setOf("app.example.com"), excluded))
        assertTrue(isExcludedWebOrigin(setOf("APP.Example.COM"), excluded))
        assertTrue(isExcludedWebOrigin(setOf("app.example.com:8087"), excluded))
        assertTrue(isExcludedWebOrigin(setOf("example.org."), excluded))
        assertFalse(isExcludedWebOrigin(setOf("example.com"), excluded))
        assertFalse(isExcludedWebOrigin(setOf("evil.app.example.com"), excluded))
        assertFalse(isExcludedWebOrigin(setOf("app.example.com.evil.test"), excluded))
        assertFalse(isExcludedWebOrigin(setOf("myexample.org"), excluded))
        assertTrue(isExcludedWebOrigin(setOf("::1"), buildExcludedWebDomains("::1")))
    }

    @Test
    fun anyClaimedWebDomainExcludesTheRequest() {
        val excluded = buildExcludedWebDomains("app.example.com")
        assertTrue(isExcludedWebOrigin(listOf("other.test", "app.example.com"), excluded))
    }

    @Test
    fun loggingIsOffUntilPreferencesAreApplied() {
        assertEquals(org.tinylog.Level.OFF, DynamicLevelLoggingProvider().activeLevel)
    }
}
