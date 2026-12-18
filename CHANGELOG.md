## 0.24.0

* New optional `com.keevault.flutter_autofill_service.EXCLUDED_WEB_DOMAINS` application meta-data: a comma separated list of hosts (such as your own web app) that never receive autofill or save prompts. Hosts are matched exactly, with no subdomains.
* Requests whose activity component is the Android framework package (`android`, for example the resolver and chooser) are now declined, as the built-in exclusion list always intended. Previously they were offered with an untrusted `appId`. Framework view node IDs (`android.R.id.*`) in other apps do not cause exclusion.
* Refuse to reply (`resultWithDataset` and a non-null `resultWithDatasets` return `false`) when the app or focused web domain of the screen being filled differs from the `AutofillMetadata` the consumer was given. The reply is built from the structure Android attaches when the user taps the suggestion, which can differ from the one the metadata came from. Nothing is sent to the autofill framework and the activity stays open (with a cancelled result, in case the user backs out), so your app can tell the user why nothing was filled and then decline with `resultWithDatasets(null)`, which closes the activity. Each later reply is checked again.
* Digital Asset Links checks now honour wildcard App Links declarations: `*.example.com` verifies subdomains of `example.com` (not `example.com` itself), matching how Android's intent filters treat it. An exact declaration still wins.
* Log a specific warning when the DAL check is impossible because the requesting package is not visible to the autofill service (package visibility filtering); domains stay unverified, as before. Apps that need DAL checks for non-browser apps must declare the Google Play restricted `QUERY_ALL_PACKAGES` permission in their own manifest.
* New `AutofillMetadata.appSigningCertSha256` and `AutofillMetadata.appSigningCertKind`: SHA-256 fingerprints (as in `assetlinks.json`, e.g. `14:6D:E9:...`) of the signing certificates of the app being filled, and their shape, so you can pin an app's identity per entry and detect a different APK that uses the same package name. Only filled when `appIdTrusted` is `true` and the app is visible to yours (`QUERY_ALL_PACKAGES`), otherwise empty with kind `none`. Android reports one of two mutually exclusive shapes: `single` (one signer; the list is its key rotation lineage, oldest first, with the current certificate last, also available as `appSigningCertCurrentSha256`) or `multiple` (several independent signers; the list is a set). They must be compared differently, so "any pinned fingerprint is present" is not a safe test: it lets through an APK signed only by a key the app has since retired.
* New `AutofillMetadata.appSigningCertSource` (`none`, `fillRequest` or `activity`). Without `QUERY_ALL_PACKAGES`, Android 11+ usually hides the app being filled from the autofill service, but makes it visible once the framework starts your autofill activity for a result on its behalf. When the service could not read the signing certificates, the plugin now reads them in the activity before `getAutofillMetadata` returns (source `activity`), and the reply is compared with those.
* Web domains of non-browser apps that the service could not check because the app was not visible to it are checked again in the activity, the same way, before `getAutofillMetadata` returns. A domain only ever becomes `dalVerified` or `userSelected`, as the service would have reported it.
* New `AppSignerPin`: an immutable, JSON serialisable pin of an app's signing identity for trust on first use. For a single signer it pins the current certificate and `match` reports `matches`, `matchesRotated` (the app rotated forward; re-pin) or `mismatch` (including a rollback to a lineage that lacks the pinned certificate); for several signers it pins the whole set and requires equality. A change of kind is a mismatch. `unavailable` is reported when there is nothing to compare.
* The reply is also refused if the signing certificates (or their kind) of the app being filled changed between the request being shown and the reply (in the same way as for a changed `appId` or domain: `false`, activity left open). Certificates that were not visible when the request was shown (kind `none`) are unknown and not compared: without `QUERY_ALL_PACKAGES`, Android 11+ usually makes the app visible only once it starts your activity, so they commonly appear by the time of the reply.
* New `DigitalAssetLinks.grantsGetLoginCreds` and `grantsGetLoginCredsToApp` helpers: given an `assetlinks.json` body and the app's `appId`, `appSigningCertSha256` and `appSigningCertKind` (or just its `AutofillMetadata`), they tell you whether the site grants that app the `delegate_permission/common.get_login_creds` relation. For a single-signer app only its current certificate is compared with the site's list (so a site that still lists a retired key does not approve a lineage that merely contains it); for several signers every one of them must be listed by the same statement. Unlike `dalVerified` it does not need App Links or Android 12 (but, on Android 10 and 11, `webDomains` is still empty for non-browser apps so the domain has to come from your own saved entry). `handle_all_urls`, web targets and `include` statements are ignored. You fetch the file yourself: see the Readme for the rules to follow.
* Android 13+ fill dialog: the unlock suggestion now has its own prominent button instead of reusing the small dropdown row. The button colours can be restyled.
* New optional `AutofillPreferences.dialogHeaderText`: a subtitle shown above the unlock button in the fill dialog.

## 0.23.0

* Fix example app configuration to prohibit malicious installed apps from forging requests for other apps/sites - https://github.com/kee-org/flutter_autofill_service/security/advisories/GHSA-7g4g-ggjf-xjvr
* Prevent incidental logging of typed secrets - https://github.com/kee-org/flutter_autofill_service/security/advisories/GHSA-3gjj-334c-pr82
* Add optional ID field to PwDataset - https://github.com/kee-org/flutter_autofill_service/security/advisories/GHSA-v8w7-2wj8-3m27
* New trust signals to help you decide whether a request is genuine or should be blocked and/or referred to the end user for a decision - https://github.com/kee-org/flutter_autofill_service/security/advisories/GHSA-ghq9-vv2r-5pwq
   * **Breaking:** `AutofillMetadata.packageNames` (a set) is replaced by `AutofillMetadata.appId` (a single nullable string, null when no app could be identified). The ID is taken from the most reliable source available: the activity component package, then the package ID of the view nodes, then (least reliable) the window title.
   * Many additional trust signals are now available too - see the updated Readme for the full list.
   * To keep users of your apps secure against spoofing attacks it is important to understand these signals.
* Logging now defaults to off until the stored `enableDebug` preference is applied, which the plugin now does when it attaches to a Flutter engine.
* Excluded packages (system apps, your own app and any listed in the new optional `com.keevault.flutter_autofill_service.EXCLUDED_PACKAGES` meta-data) are now checked before anything else, so they no longer trigger save prompts. Your own package is excluded automatically; the hard-coded `com.keevault.keevault` entry is gone.
* Credentials are now only filled into visible fields that belong to the focused web domain (or, for requests without a web origin, to no web domain). Fields that are hidden or 1 pixel or less in width or height are skipped.
* New opt-in in-app selection flow: with `AutofillPreferences.useInAppSelection` enabled, the unlock suggestion opens your app so the user can pick an entry once, and it is then filled directly with no further taps. Reply with `resultWithDataset`. Default is `false`, which keeps the existing behaviour.
* New `AutofillPreferences.useEphemeralDataset` preference (default `true`; Android 12+ with `useInAppSelection` only): `true` fills once and keeps offering the unlock suggestion, `false` lets Android remember the chosen entry for the session.
* Use distinct request codes for the unlock and "Use a different entry" PendingIntents
* Fix username and password field IDs being swapped when building save info in the replacement fill response
* (legacy fill pathway): Changed return API for interactively selected items since they no longer autofill a dataset and sometimes fully ignore it unless wrapped in a fillresponse.

## 0.22.0

* Improved documentation and resilience of logging configuration
* Update to Gradle 9

## 0.21.0

* Improved support for autofilling into recent releases of the Google Chrome browser and apps that embed it
* Update to Kotlin 2.2, Gradle 8.13 and Android API 36
* Use additional data sources for determining the app package ID for filling - this may enable AutoFill in some apps that have previously not worked
* Improved handling of multi-screen sign-in form detection
* Improved detection of some username and password fields
* Improved handling of manual (forced) requests

## 0.20.0

* Support Kotlin v2

## Intermediate versions

* Avoid including text in pinned IME responses
* Use explicit intents where required
* Change number of results returned when IME demands
* Enable different icon for pinned dataset
* Disable longpress authentication launch intent
* Enable no tinting of IME icons
* Log 0 passwords rather than respond with fake dataset
* DynamicLevelLoggingProvider for tinylog included so library consumers can adjust log level at runtime
* Match additional username and password fields
* Partial disabled implementation of Dialog Fill feature
* Clear last intent when library consumer tells us save has been handled
* Gracefully handle faulty AutofillManager on device
* Match additional fields and treat signup fields differently
* Forward compatilibilty mode flag to save metadata
* Protect against non-text autofill values

## 0.14.0

* Fix crashes on non-Android platforms by updating to new Dart plugin declaration format
* Remove mentions of iOS

## 0.0.1

* TODO: Describe initial release.
