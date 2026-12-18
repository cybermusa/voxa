<p align="center">
  <img src="docs/banner.png" alt="Voxa: speak, it's written" width="100%">
</p>

<p align="center">
  <a href="https://github.com/cybermusa/voxa/releases/latest/download/Voxa.apk"><img src="https://img.shields.io/badge/Download-Voxa.apk-6D4CFF?style=for-the-badge&logo=android&logoColor=white" alt="Download Voxa.apk"></a>
  &nbsp;
  <a href="https://github.com/cybermusa/voxa/releases/latest"><img src="https://img.shields.io/github/v/release/cybermusa/voxa?style=for-the-badge&label=Version&color=4F8BFF" alt="Latest version"></a>
  &nbsp;
  <img src="https://img.shields.io/badge/Android-8.0%2B-1B1916?style=for-the-badge" alt="Android 8.0+">
</p>

<p align="center">
  <b>Voxa</b> is a floating voice-typing mic for Android.<br>
  Tap it in any app, speak in Bangla, English or both, press ✓, and your words are ready to paste.
</p>

---

## Why Voxa

Phone keyboards struggle with Bangla, and they struggle even more when Bangla and English are mixed in one sentence, the way most of us actually talk. Voxa sends your voice to Google Gemini and brings back clean, punctuated text that keeps your own mix of languages.

It works on top of the keyboard you already use. Nothing to replace, nothing to relearn.

## Highlights

|  |  |
|---|---|
| **Floating mic** | A small mic that sits on the edge of your screen, over any app. When you are not using it, it tucks itself into the edge and leaves only a faint tab. |
| **Built for Banglish** | Bangla stays in Bangla script, English words stay in English: *"আজকে meeting টা cancel হয়েছে"*. Or choose Bangla only, or English only, with automatic translation. |
| **Live streaming (optional)** | Turn on *Instant streaming* in Settings and your voice streams to Gemini's live transcription while you speak, so the text builds up in the background and is ready the moment you press ✓. If streaming is ever unavailable, Voxa switches to the standard method on its own. |
| **Clean writing** | Fillers like *um* and *uh* are removed, self-corrections are respected, and punctuation is fixed in a final pass. |
| **Free to run** | Uses your own free Gemini API key with `gemini-3.5-flash-lite` by default. Optionally let Voxa pick a free model by itself, check it every day, and switch if one stops working. |
| **Never loses a word** | If the internet drops, the recording is kept in History so you can send it again later. |
| **Private** | Your key, your history and your settings stay on your phone. There is no Voxa server in between. |
| **Bangla or English app** | The whole app is available in Bangla and in English. |

## A look inside

<p align="center">
  <img src="docs/screens.png" alt="Voxa screens: Home, Settings, Language, Updates" width="100%">
</p>

<table>
  <tr>
    <td width="55%"><img src="docs/floating-mic.png" alt="Floating mic states"></td>
    <td>
      <h3>How it works</h3>
      <ol>
        <li><b>Tap</b> the floating mic, or the small tab on the edge of the screen.</li>
        <li><b>Speak</b> naturally. Press <b>✕</b> to cancel at any time.</li>
        <li>Press <b>✓</b>. The text is copied, and Gboard shows it as a one-tap paste suggestion.</li>
      </ol>
      <p>Say <i>"new line"</i>, <i>"comma"</i> or <i>"question mark"</i> (or <i>"নতুন লাইন"</i>, <i>"কমা"</i>, <i>"প্রশ্নবোধক চিহ্ন"</i>) and Voxa formats the text for you.</p>
    </td>
  </tr>
</table>

## Get started

1. **[Download Voxa.apk](https://github.com/cybermusa/voxa/releases/latest/download/Voxa.apk)** and open it to install. Allow installing from your browser if Android asks.
2. Open Voxa and choose the app language.
3. Follow **Permissions & setup**: microphone, a free Gemini API key from [Google AI Studio](https://aistudio.google.com/apikey), and *Display over other apps*.
4. Tap **Turn on**. The floating mic appears; you are ready.

> **"App was denied access"?** Android protects this permission for apps installed outside the Play Store.
> Open *Settings → Apps → Voxa*, tap **⋮** in the top-right corner, choose **Allow restricted settings**, then try again.

## Updates

Voxa checks this repository for new releases every time it opens. When a new version is out, the app shows an update screen with a single **Download** button, and it stays locked until the update is installed, so everyone is always on the latest version. Your key, settings and history are kept.

## Privacy

- Audio is sent only to Google's Gemini API, using your own key, and only while you are dictating.
- Your API key, history and settings are stored only on your device.
- With a free Gemini key, Google may use submitted audio to improve its services. Avoid dictating highly sensitive information.

## For developers

<details>
<summary><b>Build from source</b></summary>

Requirements: Android SDK 35, JDK 17 or newer.

The release signing key used by the GitHub workflow is stored in `signing/`, so anyone can read it; move it to repository secrets if you want it private. To build a signed APK, place your keystore next to the project and add `keystore.properties` in the project root:

```properties
storeFile=your-release-key.jks
storePassword=…
keyAlias=…
keyPassword=…
```

```bash
./gradlew assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
```

Without `keystore.properties` the release build is unsigned. Updates must always be signed with the same key, or Android will refuse to install them over the existing app.

`./gradlew testReleaseUnitTest` renders every screen to `app/build/screenshots/` with Robolectric.
</details>

<details>
<summary><b>Publishing a new version</b></summary>

1. In `app/build.gradle.kts`, raise `versionCode` and `versionName` (for example `5.10`).
2. Write the changes in **`dist/RELEASE_NOTES.md`**, one per line; the app shows them on its update screen.
3. Commit and push to `main`.
4. The **Publish release** workflow builds the APK from source, signs it with the key in `signing/` (or with the repository secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` if you set them), creates the release `v5.10` and attaches `Voxa.apk`.

Every installed copy older than the new tag will ask for the update the next time it opens.
</details>

<details>
<summary><b>Project structure</b></summary>

| File | What it does |
|---|---|
| `OverlayService.kt` | The floating mic, auto-hide, recording flow |
| `BubbleView.kt` | Draws the mic, the ✕ ✓ pill and the edge tab |
| `LiveStream.kt` | Live WebSocket transcription (Gemini Live API), flush on pauses, fast finish |
| `LiveTranscriber.kt` | Recording, speech detection, streaming and the standard fallback |
| `GeminiClient.kt` | Gemini API calls, prompts, AAC upload, punctuation pass |
| `AacEncoder.kt` | Compresses audio before upload |
| `ModelPicker.kt` | Finds a free Gemini model for the key |
| `Updater.kt` | Checks GitHub Releases and enforces updates |
| `MainActivity.kt`, `Ui.kt` | The app screens and design system |
| `dist/` | The released APK and its release notes |
| `History.kt`, `Prefs.kt`, `Lang.kt` | History, settings, app language |
</details>

---

<p align="center">
  <img src="docs/icon.png" width="64" alt="Voxa icon"><br>
  <sub>Voxa · your key, your phone</sub>
</p>
