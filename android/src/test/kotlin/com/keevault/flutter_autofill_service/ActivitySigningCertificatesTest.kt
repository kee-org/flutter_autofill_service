package com.keevault.flutter_autofill_service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Without QUERY_ALL_PACKAGES, Android 11+ usually hides the app being filled from the service when
 * the fill request arrives and makes it visible once the framework starts our activity for a
 * result on its behalf. These tests check that the activity completes the metadata with the
 * certificates it can then read, only when it should, and that the reply check then holds the
 * reply to them.
 */
class ActivitySigningCertificatesTest {

    private companion object {
        const val CERT_A = "14:6D:E9:AA:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB"
        const val CERT_B = "BA:78:16:BF:8F:01:CF:EA:41:41:40:DE:5D:AE:22:23:B0:03:61:A3:96:17:7A:9C:B4:10:FF:61:F2:00:15:AD"
        const val APP = "com.example.app"
    }

    /** The shape of the launch metadata when the app was not visible to the service. */
    private val unseen = AutofillMetadata(
        appId = APP,
        appIdSource = AppIdSource.COMPONENT,
        webDomains = emptySet(),
        saveInfo = null,
    )

    private val single = SigningCertificates(AppSigningCertKind.SINGLE, listOf(CERT_A))

    private class RecordingLookup(private val answer: SigningCertificates) : (String) -> SigningCertificates {
        val asked = mutableListOf<String>()
        override fun invoke(packageName: String): SigningCertificates {
            asked += packageName
            return answer
        }
    }

    @Test
    fun certificatesVisibleInTheActivityAreAdded() {
        val lookup = RecordingLookup(single)
        val completed = unseen.withSigningCertificatesReadInActivity(lookup)
        assertEquals(listOf(APP), lookup.asked)
        assertEquals(listOf(CERT_A), completed.appSigningCertSha256)
        assertEquals(AppSigningCertKind.SINGLE, completed.appSigningCertKind)
        assertEquals(AppSigningCertSource.ACTIVITY, completed.appSigningCertSource)
        // nothing else changes
        assertEquals(unseen, completed.copy(
            appSigningCertSha256 = emptyList(),
            appSigningCertKind = AppSigningCertKind.NONE,
            appSigningCertSource = AppSigningCertSource.NONE,
        ))
    }

    @Test
    fun severalSignersKeepTheirKind() {
        val multiple = SigningCertificates(AppSigningCertKind.MULTIPLE, listOf(CERT_A, CERT_B))
        val completed = unseen.withSigningCertificatesReadInActivity { multiple }
        assertEquals(listOf(CERT_A, CERT_B), completed.appSigningCertSha256)
        assertEquals(AppSigningCertKind.MULTIPLE, completed.appSigningCertKind)
    }

    @Test
    fun stillInvisibleLeavesTheMetadataAlone() {
        assertSame(unseen, unseen.withSigningCertificatesReadInActivity { SigningCertificates.NONE })
        // an inconsistent answer is treated as nothing
        assertSame(unseen, unseen.withSigningCertificatesReadInActivity { SigningCertificates(AppSigningCertKind.SINGLE, emptyList()) })
    }

    @Test
    fun certificatesReadAtTheFillRequestAreNotReplaced() {
        val seen = unseen.copy(
            appSigningCertSha256 = listOf(CERT_A),
            appSigningCertKind = AppSigningCertKind.SINGLE,
            appSigningCertSource = AppSigningCertSource.FILL_REQUEST,
        )
        val lookup = RecordingLookup(SigningCertificates(AppSigningCertKind.SINGLE, listOf(CERT_B)))
        assertSame(seen, seen.withSigningCertificatesReadInActivity(lookup))
        assertTrue(lookup.asked.isEmpty())
    }

    @Test
    fun packagesChosenByTheAppBeingFilledAreNeverLookedUp() {
        for (source in listOf(AppIdSource.VIEW_NODE, AppIdSource.WINDOW_TITLE, AppIdSource.NONE)) {
            val untrusted = unseen.copy(appIdSource = source)
            val lookup = RecordingLookup(single)
            assertSame(untrusted, untrusted.withSigningCertificatesReadInActivity(lookup))
            assertTrue(lookup.asked.isEmpty())
        }
        val lookup = RecordingLookup(single)
        val noApp = unseen.copy(appId = null)
        assertSame(noApp, noApp.withSigningCertificatesReadInActivity(lookup))
        assertTrue(lookup.asked.isEmpty())
    }

    @Test
    fun sourceAtTheFillRequestFollowsTheCertificates() {
        assertEquals(AppSigningCertSource.NONE, AppSigningCertSource.atFillRequest(emptyList()))
        assertEquals(AppSigningCertSource.FILL_REQUEST, AppSigningCertSource.atFillRequest(listOf(CERT_A)))
    }

    @Test
    fun sourceSurvivesTheLaunchIntentJsonAndDefaultsToNone() {
        val completed = unseen.withSigningCertificatesReadInActivity { single }
        val json = completed.toJsonString()
        assertTrue(json.contains("\"appSigningCertSource\":\"activity\""))
        assertEquals(completed, AutofillMetadata.fromJsonString(json))
        val older = "{\"appId\":\"$APP\",\"appIdSource\":\"component\",\"webDomains\":[]," +
            "\"appSigningCertSha256\":[],\"appSigningCertKind\":\"none\"}"
        assertEquals(AppSigningCertSource.NONE, AutofillMetadata.fromJsonString(older).appSigningCertSource)
        val fillRequest = unseen.copy(
            appSigningCertSha256 = listOf(CERT_A),
            appSigningCertKind = AppSigningCertKind.SINGLE,
            appSigningCertSource = AppSigningCertSource.FILL_REQUEST,
        )
        assertTrue(fillRequest.toJsonString().contains("\"appSigningCertSource\":\"fillRequest\""))
    }

    // Once the activity has read them, the certificates are known to the reply check, which then
    // requires the reply to be for the same signer again.

    @Test
    fun replyForTheSignerReadInTheActivityIsFilled() {
        val shown = unseen.withSigningCertificatesReadInActivity { single }.fillTarget()
        val current = FillTarget(APP, AppIdSource.COMPONENT, null, listOf(CERT_A), AppSigningCertKind.SINGLE)
        assertNull(fillTargetMismatch(shown, current))
    }

    @Test
    fun replyForADifferentOrVanishedSignerIsRefusedOnceTheActivityHasReadOne() {
        val shown = unseen.withSigningCertificatesReadInActivity { single }.fillTarget()
        val other = FillTarget(APP, AppIdSource.COMPONENT, null, listOf(CERT_B), AppSigningCertKind.SINGLE)
        assertEquals("the signing certificates of the app being filled changed", fillTargetMismatch(shown, other))
        assertNotNull(fillTargetMismatch(shown, other.copy(appSigningCertSha256 = emptyList(), appSigningCertKind = AppSigningCertKind.NONE)))
    }
}
