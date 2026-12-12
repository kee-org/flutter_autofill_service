package com.keevault.flutter_autofill_service

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`

/**
 * Without QUERY_ALL_PACKAGES the service cannot ask Android whether a non-browser app is verified
 * for the web domains it shows (App Links), because the app is not visible to it. The activity
 * usually can, so it re-checks them. These tests check that it only ever upgrades a domain the way
 * the service would have reported it, judges each domain on its own, and never asks about a
 * package the app being filled chose.
 */
class ActivityDomainVerificationTest {

    private companion object {
        const val S = 31
        const val R = 30
        const val APP = "com.example.app"
        const val BANK = "bank.example"
        const val EVIL = "evil.example"
        const val VERIFIED = DomainVerificationUserState.DOMAIN_STATE_VERIFIED
        const val SELECTED = DomainVerificationUserState.DOMAIN_STATE_SELECTED
        const val NONE = DomainVerificationUserState.DOMAIN_STATE_NONE
    }

    /** A WebView login in a non-browser app that the service could not check. */
    private val unchecked = AutofillMetadata(
        appId = APP,
        appIdSource = AppIdSource.COMPONENT,
        webDomains = setOf(WebDomain("https", BANK, focused = true)),
        isWebOrigin = true,
        saveInfo = null,
    )

    private class RecordingLookup(private val answer: Map<String, Int>?) : (String) -> Map<String, Int>? {
        val asked = mutableListOf<String>()
        override fun invoke(packageName: String): Map<String, Int>? {
            asked += packageName
            return answer
        }
    }

    private fun AutofillMetadata.domain(name: String) = webDomains.single { it.domain == name }

    @Test
    fun domainVerifiedForTheAppBecomesVerified() {
        val lookup = RecordingLookup(mapOf(BANK to VERIFIED))
        val checked = unchecked.withDomainsVerifiedInActivity(lookup)
        assertEquals(listOf(APP), lookup.asked)
        assertEquals(WebDomain("https", BANK, dalVerified = true, userSelected = false, focused = true), checked.domain(BANK))
        // nothing else changes
        assertEquals(unchecked, checked.copy(webDomains = unchecked.webDomains))
    }

    @Test
    fun userSelectedDomainIsReportedButNotVerified() {
        val checked = unchecked.withDomainsVerifiedInActivity { mapOf(BANK to SELECTED) }
        assertFalse(checked.domain(BANK).dalVerified)
        assertTrue(checked.domain(BANK).userSelected)
        assertTrue(checked.domain(BANK).focused)
        // already reported as user selected: nothing to change
        val selected = unchecked.copy(webDomains = setOf(WebDomain("https", BANK, userSelected = true, focused = true)))
        assertSame(selected, selected.withDomainsVerifiedInActivity { mapOf(BANK to SELECTED) })
    }

    @Test
    fun verifiedDomainIsNoLongerReportedAsUserSelected() {
        val selected = unchecked.copy(webDomains = setOf(WebDomain("https", BANK, userSelected = true, focused = true)))
        val checked = selected.withDomainsVerifiedInActivity { mapOf(BANK to VERIFIED) }
        assertTrue(checked.domain(BANK).dalVerified)
        assertFalse(checked.domain(BANK).userSelected)
    }

    @Test
    fun undeclaredOrUnverifiedDomainStaysUnverified() {
        assertSame(unchecked, unchecked.withDomainsVerifiedInActivity { mapOf(BANK to NONE) })
        assertSame(unchecked, unchecked.withDomainsVerifiedInActivity { mapOf("other.example" to VERIFIED) })
        assertSame(unchecked, unchecked.withDomainsVerifiedInActivity { emptyMap() })
    }

    @Test
    fun stillInvisibleLeavesTheMetadataAlone() {
        assertSame(unchecked, unchecked.withDomainsVerifiedInActivity { null })
    }

    @Test
    fun eachDomainIsJudgedOnItsOwn() {
        val two = unchecked.copy(webDomains = setOf(WebDomain("https", BANK, focused = true), WebDomain("https", EVIL)))
        val checked = two.withDomainsVerifiedInActivity { mapOf(BANK to VERIFIED, EVIL to SELECTED) }
        assertTrue(checked.domain(BANK).dalVerified)
        assertFalse(checked.domain(EVIL).dalVerified)
        assertTrue(checked.domain(EVIL).userSelected)
        assertFalse(checked.domain(EVIL).focused)
    }

    @Test
    fun verifiedDomainsAreNeverDowngradedOrLookedUpAgain() {
        val verified = unchecked.copy(webDomains = setOf(WebDomain("https", BANK, dalVerified = true, focused = true)))
        val lookup = RecordingLookup(mapOf(BANK to NONE))
        assertSame(verified, verified.withDomainsVerifiedInActivity(lookup))
        assertTrue(lookup.asked.isEmpty())
        // a verified domain beside an unverified one keeps its state
        val mixed = unchecked.copy(webDomains = setOf(WebDomain("https", BANK, dalVerified = true, focused = true), WebDomain("https", EVIL)))
        val checked = mixed.withDomainsVerifiedInActivity { mapOf(BANK to NONE, EVIL to VERIFIED) }
        assertTrue(checked.domain(BANK).dalVerified)
        assertTrue(checked.domain(EVIL).dalVerified)
    }

    @Test
    fun noDomainsMeansNothingToLookUp() {
        val native = unchecked.copy(webDomains = emptySet(), isWebOrigin = false)
        val lookup = RecordingLookup(mapOf(BANK to VERIFIED))
        assertSame(native, native.withDomainsVerifiedInActivity(lookup))
        assertTrue(lookup.asked.isEmpty())
    }

    @Test
    fun wildcardDeclarationsAndCaseAreHandledLikeTheService() {
        val sub = unchecked.copy(webDomains = setOf(WebDomain("https", "Login.Bank.Example", focused = true)))
        assertTrue(sub.withDomainsVerifiedInActivity { mapOf("*.$BANK" to VERIFIED) }.webDomains.single().dalVerified)
        // a wildcard does not cover the parent domain itself
        assertSame(unchecked, unchecked.withDomainsVerifiedInActivity { mapOf("*.$BANK" to VERIFIED) })
        val upper = unchecked.copy(webDomains = setOf(WebDomain("https", "Bank.Example", focused = true)))
        assertTrue(upper.withDomainsVerifiedInActivity { mapOf(BANK to VERIFIED) }.webDomains.single().dalVerified)
    }

    @Test
    fun packagesChosenByTheAppBeingFilledAreNeverLookedUp() {
        for (source in listOf(AppIdSource.VIEW_NODE, AppIdSource.WINDOW_TITLE, AppIdSource.NONE)) {
            val untrusted = unchecked.copy(appIdSource = source)
            val lookup = RecordingLookup(mapOf(BANK to VERIFIED))
            assertSame(untrusted, untrusted.withDomainsVerifiedInActivity(lookup))
            assertTrue(lookup.asked.isEmpty())
        }
        val lookup = RecordingLookup(mapOf(BANK to VERIFIED))
        val noApp = unchecked.copy(appId = null)
        assertSame(noApp, noApp.withDomainsVerifiedInActivity(lookup))
        assertTrue(lookup.asked.isEmpty())
    }

    @Test
    fun verifiedDomainsSurviveTheLaunchIntentJsonAndTheReplyCheck() {
        val checked = unchecked.withDomainsVerifiedInActivity { mapOf(BANK to VERIFIED) }
        assertEquals(checked, AutofillMetadata.fromJsonString(checked.toJsonString()))
        // verification does not change which domain is focused, so the reply is still allowed
        assertNull(fillTargetMismatch(checked.fillTarget(), FillTarget(APP, AppIdSource.COMPONENT, BANK)))
    }

    @Test
    fun certificatesAndDomainsAreCompletedTogether() {
        val single = SigningCertificates(AppSigningCertKind.SINGLE, listOf("AA:BB"))
        val completed = unchecked
            .withSigningCertificatesReadInActivity { single }
            .withDomainsVerifiedInActivity { mapOf(BANK to VERIFIED) }
        assertEquals(AppSigningCertSource.ACTIVITY, completed.appSigningCertSource)
        assertTrue(completed.domain(BANK).dalVerified)
    }

    // domainVerificationHostStates: the lookup the activity uses.

    @Test
    fun hostStatesAreReadFromAndroid() {
        val states = mapOf(BANK to VERIFIED)
        val userState = mock(DomainVerificationUserState::class.java)
        `when`(userState.hostToStateMap).thenReturn(states)
        val manager = mock(DomainVerificationManager::class.java)
        `when`(manager.getDomainVerificationUserState(APP)).thenReturn(userState)
        val context = mock(Context::class.java)
        `when`(context.getSystemService(Context.DOMAIN_VERIFICATION_SERVICE)).thenReturn(manager)
        assertEquals(states, domainVerificationHostStates(context, APP, S))
    }

    @Test
    fun invisiblePackageHasNoHostStates() {
        val manager = mock(DomainVerificationManager::class.java)
        `when`(manager.getDomainVerificationUserState(APP)).thenThrow(PackageManager.NameNotFoundException())
        val context = mock(Context::class.java)
        `when`(context.getSystemService(Context.DOMAIN_VERIFICATION_SERVICE)).thenReturn(manager)
        assertNull(domainVerificationHostStates(context, APP, S))
    }

    @Test
    fun noHostStatesBeforeAndroid12() {
        val context = mock(Context::class.java)
        assertNull(domainVerificationHostStates(context, APP, R))
        verifyNoInteractions(context)
    }
}
