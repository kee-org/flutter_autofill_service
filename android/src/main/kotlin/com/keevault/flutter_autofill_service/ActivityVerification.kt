package com.keevault.flutter_autofill_service

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.os.Build
import io.github.oshai.kotlinlogging.KotlinLogging

private val logger = KotlinLogging.logger {}

// Android 11+ hides most other apps from one that has not declared QUERY_ALL_PACKAGES, so the
// autofill service often cannot look up the app being filled when the fill request arrives.
// Android makes an app visible to yours once it launches one of your activities for a result,
// which is how the autofill framework starts the authentication activity on behalf of the app
// being filled. The functions here complete the launch metadata with what can only be looked up
// once that has happened. They only ever ask about AutofillMetadata.appId when it comes from the
// system-supplied component: every other source is chosen by the app being filled.

/**
 * The verification state Android reports for [host] (the lower case form of [domain]), or null
 * if the app declares no matching host. An exact declaration wins. Otherwise a wildcard
 * declaration `*.parent` applies to any strict subdomain of `parent`, the way Android's intent
 * filters match it, and the best state of all matching wildcards is used.
 */
internal fun domainVerificationState(hostMap: Map<String, Int>, domain: String, host: String): Int? {
    (hostMap[domain] ?: hostMap[host])?.let { return it }
    val wildcardStates = hostMap.filter { (declared, _) ->
        declared.startsWith("*.") && declared.length > 2 &&
                host.endsWith(declared.substring(1).lowercase())
    }.values
    return when {
        DomainVerificationUserState.DOMAIN_STATE_VERIFIED in wildcardStates -> DomainVerificationUserState.DOMAIN_STATE_VERIFIED
        DomainVerificationUserState.DOMAIN_STATE_SELECTED in wildcardStates -> DomainVerificationUserState.DOMAIN_STATE_SELECTED
        else -> wildcardStates.firstOrNull()
    }
}

/**
 * Android's App Links verification states for [packageName] (host to
 * `DomainVerificationUserState.DOMAIN_STATE_*`), or null if they cannot be read: before Android 12
 * (there is no public API), or if the package is not installed or not visible to this app.
 */
internal fun domainVerificationHostStates(
    context: Context,
    packageName: String,
    sdkInt: Int = Build.VERSION.SDK_INT,
): Map<String, Int>? {
    if (sdkInt < Build.VERSION_CODES.S) return null
    return try {
        val manager = context.getSystemService(Context.DOMAIN_VERIFICATION_SERVICE) as? DomainVerificationManager
        manager?.getDomainVerificationUserState(packageName)?.hostToStateMap
    } catch (e: PackageManager.NameNotFoundException) {
        logger.info { "Domain verification is not visible in the activity either." }
        null
    } catch (e: Exception) {
        logger.warn { "Domain verification could not be read in the activity: ${e.javaClass.simpleName}" }
        null
    }
}

/**
 * Re-checks, with [lookup] (see [domainVerificationHostStates]), each web domain the service could
 * not verify when the fill request arrived. A domain Android reports as verified for
 * [AutofillMetadata.appId] becomes [WebDomain.dalVerified], and one the user only allowed the app
 * to open links for becomes [WebDomain.userSelected], exactly as the service would have reported
 * them had it been able to see the app. Nothing is ever downgraded, and [WebDomain.focused] and
 * every other field are kept.
 *
 * Returns this same instance if nothing changed: every domain is already verified, the app id does
 * not come from the system-supplied component, or [lookup] could not read the states.
 */
internal fun AutofillMetadata.withDomainsVerifiedInActivity(
    lookup: (packageName: String) -> Map<String, Int>?,
): AutofillMetadata {
    if (appIdSource != AppIdSource.COMPONENT) return this
    val packageName = appId ?: return this
    if (webDomains.all { it.dalVerified }) return this
    val hostMap = lookup(packageName) ?: return this
    var changed = false
    val checked = webDomains.map { domain ->
        if (domain.dalVerified) return@map domain
        when (domainVerificationState(hostMap, domain.domain, domain.domain.lowercase())) {
            DomainVerificationUserState.DOMAIN_STATE_VERIFIED -> {
                changed = true
                domain.copy(dalVerified = true, userSelected = false)
            }
            DomainVerificationUserState.DOMAIN_STATE_SELECTED -> if (domain.userSelected) domain else {
                changed = true
                domain.copy(userSelected = true)
            }
            else -> domain
        }
    }
    return if (changed) copy(webDomains = checked.toSet()) else this
}

/**
 * Fills in the signing certificates of [AutofillMetadata.appId] if the service could not read them
 * when the fill request arrived, by asking [lookup] (the package manager, from the activity, where
 * the app being filled is usually visible). Returns this same instance if nothing changed: the
 * certificates were already known, [AutofillMetadata.appId] does not come from the system-supplied
 * component (any other source is chosen by the app being filled, so nothing is looked up), or
 * [lookup] found nothing.
 */
internal fun AutofillMetadata.withSigningCertificatesReadInActivity(
    lookup: (packageName: String) -> SigningCertificates,
): AutofillMetadata {
    if (appSigningCertSha256.isNotEmpty() || appIdSource != AppIdSource.COMPONENT) return this
    val packageName = appId ?: return this
    val found = lookup(packageName)
    if (found.kind == AppSigningCertKind.NONE || found.sha256.isEmpty()) return this
    return copy(
        appSigningCertSha256 = found.sha256,
        appSigningCertKind = found.kind,
        appSigningCertSource = AppSigningCertSource.ACTIVITY,
    )
}
