package com.keevault.flutter_autofill_service

import android.app.Activity
import io.flutter.plugin.common.MethodChannel

/**
 * What decides where a reply's credentials go: the app being filled and the domain whose fields
 * are filled ([AssistStructureParser.fillableFields] only fills fields of the focused domain).
 */
internal data class FillTarget(
        val appId: String?,
        val appIdSource: AppIdSource,
        /** Lower case host of the focused web domain, or null if there is none. */
        val focusedHost: String?,
        /** See [AssistStructureParser.appSigningCertSha256]. */
        val appSigningCertSha256: List<String> = emptyList(),
        /** See [AssistStructureParser.appSigningCertKind]. */
        val appSigningCertKind: AppSigningCertKind = AppSigningCertKind.NONE,
)

/** The target the consumer was shown, from the metadata in the launch intent. */
internal fun AutofillMetadata.fillTarget() = FillTarget(
        appId = appId,
        appIdSource = appIdSource,
        appSigningCertSha256 = appSigningCertSha256,
        appSigningCertKind = appSigningCertKind,
        focusedHost = webDomains.firstOrNull { it.focused }?.domain?.lowercase(),
)

/**
 * The target a reply built from this structure would fill. Uses the focused entry of
 * [AssistStructureParser.webDomains] rather than [AssistStructureParser.primaryHost] so that it is
 * computed exactly like the metadata the consumer was shown (on Android 11 and below both are
 * empty for non-browser apps).
 */
internal fun AssistStructureParser.fillTarget() = FillTarget(
        appId = appId,
        appIdSource = appIdSource,
        appSigningCertSha256 = appSigningCertSha256,
        appSigningCertKind = appSigningCertKind,
        focusedHost = webDomains.firstOrNull { it.focused }?.domain?.lowercase(),
)

/**
 * Why a reply must not be sent, or null if it may be.
 *
 * The consumer chooses credentials from the [AutofillMetadata] in the launch intent, which the
 * service computed when the fill request arrived. The reply is built from the AssistStructure that
 * Android attaches to the authentication intent, which reflects the screen when the user tapped
 * the dataset and can differ (focus moved to another frame, the page navigated, the app changed
 * what it claims). Filling would then deliver the chosen credentials to a target the user never
 * approved, so the reply is refused unless both describe the same target. Missing metadata is
 * treated as a mismatch.
 *
 * If the user was shown no signing certificates, they are unknown rather than an identity of their
 * own, and are not compared. Without QUERY_ALL_PACKAGES, Android 11+ usually hides the app being
 * filled from the service when the fill request arrives, then makes it visible once the framework
 * starts our authentication activity on its behalf. So the certificates commonly appear between
 * showing and filling while nothing about the target changed. The app id, which comes from the
 * system-supplied component, is still compared. Certificates that were known when shown must still
 * be the same, so ones that change or disappear are refused.
 *
 * The returned reason is safe to log: it never contains package names or hosts.
 */
internal fun fillTargetMismatch(shown: FillTarget?, current: FillTarget): String? = when {
    shown == null -> "no metadata describes the target the user was shown"
    shown.appId != current.appId || shown.appIdSource != current.appIdSource -> "the app being filled changed"
    // A change of kind (single signer to multiple signers or back) is a change of signing identity
    // even if the fingerprints happened to be equal.
    shown.appSigningCertSha256.isNotEmpty() && (shown.appSigningCertSha256 != current.appSigningCertSha256 ||
        shown.appSigningCertKind != current.appSigningCertKind) -> "the signing certificates of the app being filled changed"
    shown.focusedHost != current.focusedHost -> "the focused web domain changed"
    else -> null
}

/**
 * Applies [fillTargetMismatch] to a reply that is about to be built. Returns null (and does
 * nothing) if the reply may be sent. Otherwise returns the reason, and has:
 *
 * * reported `false` to the consumer through [result], once;
 * * sent nothing to the autofill framework (no dataset, no credentials);
 * * left the activity open, so the consumer can tell the user why nothing was filled and then
 *   decline with `resultWithDatasets(null)`, which finishes it, or let the user back out.
 *
 * The activity's result is set to [Activity.RESULT_CANCELED] so that if the user backs out or the
 * activity is destroyed instead, the framework sees a cancelled authentication. (That is already
 * the default; setting it makes it explicit and independent of any earlier `setResult`.) A later
 * reply overwrites it: a decline sets `RESULT_OK` with no authentication result, and a successful
 * reply sets `RESULT_OK` with its response. A later reply for a changed target is checked afresh
 * and refused again.
 */
internal fun refuseReplyIfTargetChanged(
        shown: FillTarget?,
        current: FillTarget,
        activity: Activity,
        result: MethodChannel.Result,
): String? {
    val reason = fillTargetMismatch(shown, current) ?: return null
    activity.setResult(Activity.RESULT_CANCELED)
    result.success(false)
    return reason
}
