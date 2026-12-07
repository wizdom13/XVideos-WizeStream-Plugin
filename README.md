# XVideos for WizeStream

A Kotlin service plugin implementing **native WizeStream plugin API 2.0**. It adds
**XVideos** to WizeStream's service selector and uses the host's networking, player,
search, subscriptions, history, local playlists, and download interface.

- **Plugin:** `org.wizestream.plugin.xvideos`, version **1.1.0** (`versionCode: 5`).
- **Host:** WizeStream with `kiosk-filters` (version code at least `1063000`), Android **7/API 24 or newer**.
  the native-plugin release compatibility fix and completed-HLS download support.
- **Android:** **7/API 24 or newer**.
- **Contract:** `host: "wizestream"`, `apiVersion: "2.0"`.
- **Access:** public, anonymous content; no account or API key is required by the plugin.
- **Audience:** adults only. The signed catalog entry declares `nsfw: true`, and extracted
  videos report an age limit of **18**.

[WizeStream](https://github.com/wizdom13/WizeStream) ·
[Plugin API and installation guide](https://github.com/wizdom13/WizeStream/blob/pipe/docs/plugins.md) ·
[Report a plugin issue](https://github.com/wizdom13/XVideos-WizeStream-Plugin/issues)

## Supported features

| Feature | Behavior |
| --- | --- |
| Video links | Recognize modern alphanumeric watch links, older numeric links, and embed links. Preserve valid provider-published watch paths and stable video identities. |
| Search | Search public videos with encoded queries, metadata cards, and validated pagination. |
| Discovery | Browse the public **Videos** listing from the homepage, then follow its numbered continuation pages. |
| Channel navigation | Open supported uploader/profile links from video details and cards, then browse the channel's public **Videos** tab with pagination. |
| Playback | Expose advertised progressive MP4 files and HLS manifests through the host player. |
| Downloads | Return real MP4 sources to WizeStream's normal download dialog. For HLS-only videos, WizeStream 1.54.0 can offer its supported completed-HLS-to-MP4 download path. |
| Metadata | Extract available titles, thumbnails, duration, uploader details, counters, and structured upload dates. Missing metadata stays unknown. |
| Related items | Read the watch page's embedded `video_related` JSON recommendations and supported related video cards. Preserve public video links and available metadata, excluding the current video and duplicates. Pages without recommendations can still have an empty Related items tab. |
| Service icon | Load the plugin's dedicated, theme-tinted **XV** icon from the signed package. |
| Saved items | Retain the host-assigned service ID so history, local playlists, and channel subscriptions keep their identity across plugin updates. |

Search and channel continuations stay within the original query or channel and must advance.
Recognized advertisements, duplicate videos, and invalid links are excluded. Uploader navigation
uses published channel links; an uploader name alone does not create a guessed profile URL.

Version **1.0.2** fixes empty related lists on pages whose recommendations are supplied in an
inline JSON array. It reads this data from the existing watch-page response, without running
JavaScript or making another request. Missing optional metadata stays unknown, and malformed
recommendations do not prevent otherwise usable playback.

Version **1.0.1** corrected the initial discovery URL used by 1.0.0. Saved `/new/0` kiosk links
open the homepage, and later pages continue through the site's `/new/1`, `/new/2`, and subsequent
links.

Playback sources retain their signed URL query parameters and carry the necessary Referer and
Origin headers. Media sources are marked non-cacheable; extracted information uses a five-minute
cache lifetime. Progressive and adaptive sources remain distinct: a playlist URL is never
presented as a direct MP4 file.

The host determines which sources can be downloaded. Its HLS download path accepts supported,
completed, unencrypted AVC/AAC content; live, unfinished, encrypted/DRM, discontinuous, or gapped
playlists are not supported. A video must actually advertise a usable source. The plugin does not
invent download URLs or expose private download endpoints.

### Scope and access limitations

Remote playlists, comments, search suggestions, account login, private/premium libraries, and live
broadcasts are outside this version. The plugin reads structured HTML/JSON and literal player
configuration; it does not execute website JavaScript or bypass login, age verification, geographic
restrictions, DRM, or browser challenges. These responses are reported as extraction errors.

Every extraction request uses the host downloader and has a **30-second overall deadline**.
Interrupted or expired requests are cancelled. There are no hidden retries or alternate-network
fallbacks. This deadline applies to extraction requests, not media playback.

The provider can change its markup or deny requests from particular networks. Automated parser
and Android package tests use neutral offline fixtures; they do not guarantee live-site access
from every region or device.

## Install

Installation needs a **signed `.ppp` package and its matching `index.json`**. Source files and the
GitHub repository page alone are not installable packages.

For publicly accessible releases, the stable catalog URL is:

```text
https://github.com/wizdom13/XVideos-WizeStream-Plugin/releases/download/repo/index.json
```

1. In WizeStream, open **Settings → Plugins** and enable plugins.
2. Use **Install from project or URL** with the public project/catalog URL, or add the catalog
   as a repository to receive plugin updates.
3. Check the publisher, install **XVideos**, and restart WizeStream when prompted.
4. Select **XVideos** from the service selector. Search, video controls, uploader links, and
   Download use the host's normal interface.

**Private repositories:** WizeStream cannot authenticate to private GitHub project or release
URLs. While this repository is private, download the signed `.ppp` and its matching `index.json`
using an authorized GitHub session, then use **Install from file** and provide both files. Public
project/URL installation requires publicly accessible signed assets; adding a workflow does not
change repository visibility or publish a release by itself.

Keep the package and catalog from the same release together. An older saved catalog does not
match a newer package. WizeStream pins the publisher's signing key on first installation; updates
must retain that key and the plugin ID and increase `versionCode`.

Ordinary CI artifacts use temporary test keys and are **test-only**. Distribute releases signed
with the permanent publisher key. Inclusion in the shared WizeStream Plugins catalog is a
separate catalog change.

## Build and test

The plugin keeps host-provided classes out of its package. Build against the pinned WizeStream
SDK rather than bundling another copy of the extractor, Kotlin runtime, or parser libraries.

### Toolchain

- JDK **21**; CI uses Temurin **21.0.12+8**.
- Gradle **9.5.1**, through the WizeStream checkout's wrapper.
- Android SDK platform **37.0** and Build Tools **36.1.0**.
- Kotlin **2.3.21**, standalone D8 **8.13.19**, and the host's NIO desugaring configuration.
- Pinned host revision: [`375ceaeaf39c1edd4fb2e49410a692555619bf41`](https://github.com/wizdom13/WizeStream/commit/375ceaeaf39c1edd4fb2e49410a692555619bf41), WizeStream **1.54.0**.

The DEX compiler's minimum API is **23**, matching the host ABI. The package's device minimum
remains **24**; these are separate settings.

Set `ANDROID_HOME` to your Android SDK. Alternatively, create an untracked `local.properties`
containing `sdk.dir=/absolute/path/to/android-sdk` in each checkout.

### Linux or macOS

Use sibling checkouts named `WizeStream` and `XVideos-WizeStream-Plugin`. Access to a private
plugin repository requires your own GitHub credentials.

```sh
git clone --branch pipe https://github.com/wizdom13/WizeStream.git
git clone https://github.com/wizdom13/XVideos-WizeStream-Plugin.git
git -C WizeStream checkout 375ceaeaf39c1edd4fb2e49410a692555619bf41
cd WizeStream
./gradlew :app:pluginSdkJar -DskipFormatKtlint --max-workers=2 \
  '-Dorg.gradle.jvmargs=-Xmx4096M --add-opens jdk.compiler/com.sun.tools.javac.model=ALL-UNNAMED'
plugin_sdk_jar="$PWD/app/build/outputs/plugin-sdk/wizestream-plugin-api.jar"
./gradlew -p ../XVideos-WizeStream-Plugin \
  "-PpluginSdkJar=$plugin_sdk_jar" test pluginPackage
```

Use existing checkouts if already available. The package is created at
`XVideos-WizeStream-Plugin/build/repo/xvideos-wizestream-3.ppp`.

### Windows PowerShell

After checking out the same repositories and pinned host revision:

```powershell
Set-Location .\WizeStream
.\gradlew.bat :app:pluginSdkJar -DskipFormatKtlint --max-workers=2 `
  '-Dorg.gradle.jvmargs=-Xmx4096M --add-opens jdk.compiler/com.sun.tools.javac.model=ALL-UNNAMED'
if ($LASTEXITCODE -ne 0) { throw "Plugin SDK export failed" }
$pluginSdkJar = (Resolve-Path .\app\build\outputs\plugin-sdk\wizestream-plugin-api.jar).Path
.\gradlew.bat -p ..\XVideos-WizeStream-Plugin "-PpluginSdkJar=$pluginSdkJar" test pluginPackage
if ($LASTEXITCODE -ne 0) { throw "Plugin build failed" }
```

The [CI workflow](.github/workflows/ci.yml) runs fixture-based JVM extraction tests, builds the
DEX package, verifies signing with a disposable key, and exercises the packaged DEX against
WizeStream's **minified host on Android API 24 and 35**. The Android tests use the host's actual
plugin loader and shared search, stream, channel, and discovery APIs. No plugin source is compiled
into the host APK, and no live provider network request is made by these tests.

## Sign and publish a release

The [release workflow](.github/workflows/release.yml) publishes a rolling **`repo`** release only
after the exact current `main` commit passes plugin CI. It also supports manual dispatch from
`main`, with the same successful-CI requirement. Pull requests validate the workflow without
publishing a release or using the permanent signing key.

### 1. Create the persistent publisher key

Use **JDK 21** and sibling checkouts named `WizeStream` and `XVideos-WizeStream-Plugin`. Key
generation uses the host's Gradle wrapper; it does not require the exported plugin SDK or Android
SDK. First-time Gradle and dependency downloads still need network access.

Run these commands from the **XVideos-WizeStream-Plugin checkout**. They create an Ed25519 key
pair outside the repository. If this plugin already has a publisher key pair, reuse those files
and adjust the paths. `generateSigningKey` reuses an existing complete pair and refuses to replace
an incomplete pair.

#### Linux or macOS

```sh
xvideos_key_dir="$HOME/WizeStream-signing/XVideos"

../WizeStream/gradlew -p . \
  "-PpluginSigningKey=$xvideos_key_dir/signing-key.pk8" \
  "-PpluginPublicKey=$xvideos_key_dir/public-key.der" \
  generateSigningKey
```

After key generation succeeds, encode the private PKCS#8 DER file as Base64:

```sh
base64 < "$xvideos_key_dir/signing-key.pk8" | tr -d '\r\n'
```

Copy the resulting Base64 value. Encode the private file's binary bytes directly; the secret must
contain this value, rather than a file path, public key, or PEM header/footer text.

#### Windows PowerShell

```powershell
$xvideosKeyDir = Join-Path $env:USERPROFILE "WizeStream-signing\XVideos"
$xvideosPrivateKey = Join-Path $xvideosKeyDir "signing-key.pk8"
$xvideosPublicKey = Join-Path $xvideosKeyDir "public-key.der"

..\WizeStream\gradlew.bat -p . `
  "-PpluginSigningKey=$xvideosPrivateKey" `
  "-PpluginPublicKey=$xvideosPublicKey" `
  generateSigningKey
if ($LASTEXITCODE -ne 0) { throw "Signing key creation failed" }

[Convert]::ToBase64String([IO.File]::ReadAllBytes($xvideosPrivateKey)) | Set-Clipboard
```

The final command copies the exact secret value to the clipboard without printing it.

### 2. Add the GitHub repository secret

Open this repository's **Settings → Secrets and variables → Actions → Secrets → New repository
secret**. Name it **`SIGNING_KEY`**, paste the Base64 value from step 1, and click **Add secret**.
The workflow reads it as `${{ secrets.SIGNING_KEY }}`.

If GitHub CLI is already authenticated, this Linux/macOS alternative sends the value directly to
the repository secret without printing it:

```sh
base64 < "$xvideos_key_dir/signing-key.pk8" |
  tr -d '\r\n' |
  gh secret set SIGNING_KEY --app actions --repo wizdom13/XVideos-WizeStream-Plugin
```

Back up **both** key files securely and retain this pair for every release. Keep the private key
and its Base64 value out of commits, issues, and chat messages. CI's disposable test keys are
separate from the permanent publisher identity.

The workflow derives the matching public key, signs the package, verifies its signature, and
removes temporary key files afterward. GitHub supplies its publication token automatically;
`SIGNING_KEY` is the only repository secret required by the release workflow.

### 3. Publish and update

Merge the workflow into `main` and configure the secret. Successful **XVideos plugin CI** for a
push to the current `main` commit starts publication automatically. The workflow creates or
updates the rolling **`repo`** release with `xvideos-wizestream-3.ppp` and its matching `index.json`.
The package filename follows the manifest's `versionCode` for later releases.

To publish after adding the secret or recover from a failed publication, open **Actions → Release
XVideos plugin → Run workflow** and select **main**. Manual publication also requires successful
CI for the current `main` commit.

For a changed plugin, increase `versionCode` and update `versionName` in
`src/main/resources/plugin.json`, update this README, and retain the same `SIGNING_KEY`. The
workflow checks publisher identity and increasing versions, refuses to replace a versioned
package with different bytes, uploads the package before its catalog, and retains older packages
for cached catalogs. A failed index upload attempts to restore the previous signed index. A
superseded build cannot replace the current `main` release.

Public URL installation requires publicly accessible release assets. For a private repository,
use the signed package and matching catalog files as described in [Install](#install).

### Local signing and publishing

From the **WizeStream checkout**, after exporting the pinned SDK, build a signed catalog with the
same permanent key pair created in step 1.

#### Linux or macOS

```sh
plugin_sdk_jar="$PWD/app/build/outputs/plugin-sdk/wizestream-plugin-api.jar"
xvideos_key_dir="$HOME/WizeStream-signing/XVideos"

./gradlew -p ../XVideos-WizeStream-Plugin \
  "-PpluginSdkJar=$plugin_sdk_jar" \
  "-PpluginSigningKey=$xvideos_key_dir/signing-key.pk8" \
  "-PpluginPublicKey=$xvideos_key_dir/public-key.der" \
  repositoryIndex
```

#### Windows PowerShell

```powershell
$pluginSdkJar = (Resolve-Path .\app\build\outputs\plugin-sdk\wizestream-plugin-api.jar).Path
$xvideosKeyDir = Join-Path $env:USERPROFILE "WizeStream-signing\XVideos"

.\gradlew.bat -p ..\XVideos-WizeStream-Plugin `
  "-PpluginSdkJar=$pluginSdkJar" `
  "-PpluginSigningKey=$(Join-Path $xvideosKeyDir 'signing-key.pk8')" `
  "-PpluginPublicKey=$(Join-Path $xvideosKeyDir 'public-key.der')" `
  repositoryIndex
if ($LASTEXITCODE -ne 0) { throw "Signed catalog creation failed" }
```

The private key is PKCS#8 DER; the public key is X.509 DER. `repositoryIndex` builds the package,
signs its SHA-256 digest with Ed25519, verifies the signature, and produces the matching
`build/repo/index.json` with **`nsfw: true`**.

Publish the generated index and matching `.ppp` in the same HTTPS directory, keeping their exact
filenames and bytes. The index uses a relative package filename. Upload a new version's package
before updating its index, and retain older packages for clients with cached catalogs. For
subsequent releases, reuse the key pair, increase the manifest's `versionCode`, update
`versionName`, and run `repositoryIndex` again. The GitHub release workflow above performs these
publication checks automatically.

## Icon and development references

The signed package includes `icon.png`, declared by the manifest. WizeStream uses it as the
service icon after installation and restart. The [editable XV vector and rendering instructions](artwork/README.md)
are included; the transparent, single-color image follows the host's light/dark theme tint.

The implementation follows the native contract and packaging approach used by the
[PornHub WizeStream plugin](https://github.com/wizdom13/PornHub-WizeStream-Plugin). Public player
and channel field formats were checked against existing provider extractors. Embedded related
array fields were checked against [lustpress](https://github.com/sinkaroid/lustpress/blob/1ac6173e0475d81a6e2ae17cea6d1f7f40b6cd34/src/providers/xvideos/parse.rs)
and [node-xvdl](https://github.com/twlite/node-xvdl/blob/013516edd50aadd4c9a573b7dfe6e554664eafa3/src/Util.js).
Tests use synthetic, non-explicit fixtures. Provider names identify the supported service and do
not imply affiliation.

Licensed under **GPL-3.0-or-later**; see [LICENSE](LICENSE).

### Kiosk localization and freshness

The kiosk sends the selected language and content country as a standard HTTP language preference, and scopes continuation tokens to that preference. This is a locale hint, not a verified provider-side country selector or browser-personalization API. The provider can ignore it. No IP spoofing, cookies, age-verification or geographic bypass is introduced. Existing kiosk identities and stream metadata caching are unchanged. Old unscoped saved continuations require a first-page refresh. Hosts with the new plugin kiosk freshness policy revalidate visible idle listings independently of media metadata; provider homepage parity remains unverified.

### Discovery filter compatibility (candidate)

One complete provider-published listing route can be selected at a time. Only recognized first-page ranking/category/tag route shapes observed in the provider navigation are exposed; no arbitrary destination or guessed combination is accepted. Filtered continuations use a separate exact route validator; existing default and search validation is unchanged. Options are searchable and held briefly in memory. Neutral fixtures cover the candidate route grammar, not live provider behavior. CI uses exact candidate host commit `a805da767e2fc90cdc40d1ac1a7d23cf78a08a74`. Do not merge/publish before host capability and provider acceptance.
