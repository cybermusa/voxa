# Changelog

## 5.9.6
- English mode: long Bengali speech is now translated fully (long text is split and translated in parallel, and the wait grows with the length instead of giving up after 1.2 s)
- Hindi, Arabic, Urdu, Japanese and other stray letters that are left over are removed instantly on the phone

## 5.9.5
- Dictation code is exactly the 5.9.2 code again, which caught words best
- The 5.9.3 and 5.9.4 changes are removed (they caused missed words and doubled text)

## 5.9.4
- Words are caught well again (the 5.9.2 recognition settings are back) and the wait after ✓ is capped at 1.6 seconds
- Japanese, Chinese, Korean, Hindi, Arabic and other stray letters are removed from the text instantly on the phone (no extra request, no delay)

## 5.9.3
- Dictation code is exactly the fast 5.8 code again (text ready right after ✓)
- The 5.9 clean-up and language-hint changes are removed because they made dictation slower

## 5.9.2
- English-only mode: speech is detected automatically again, so English no longer comes out in Bengali letters
- Instant streaming: the last words arrive faster after ✓. If the server is slow to finish them, the live text is used once it stops changing
- Text is finished on shorter pauses (0.5 s instead of 0.9 s), so less is left when you press ✓

## 5.9.1
- Back to fast: text is ready right after you press ✓, as in 5.8
- Removed the extra clean-up request after every dictation; punctuation is fixed on the phone instantly
- The script fix (Hindi/Arabic to Bengali) only runs when such letters actually appear
- Pause timings are back to the 5.8 values

## 5.9
- Dictation no longer drifts into Hindi or Arabic/Urdu letters: such text is detected and rewritten into Bengali or English
- No stray "।" in the middle of a sentence when you pause while speaking
- Live streaming now tells the server which languages to expect (Bengali and English)
- The final clean-up passes have strict time limits, so text still appears fast

## 5.8
- Fixed repeated text with newer models (such as Gemini 3.8 Flash): earlier text is no longer sent along as context, so models cannot write it again
- A repeat is now removed even when it is worded differently, in both the standard and the streaming mode
- Better handling of Bengali vowel signs when comparing texts

## 5.7
- Instant streaming never writes the same text twice, even if the server repeats a result
- New defaults: model `gemini-3.5-flash-lite`, automatic model choice off, Instant streaming off (all can be turned on in Settings)

## 5.6
- Live streaming: your voice is sent to Gemini while you speak (Live API, `gemini-3.5-transcribe-live`), so the text is ready almost the moment you press ✓
- Only speech is streamed, and a pause tells the server to finish that part right away
- Bangla-only and English-only modes run a quick text pass, and only when the text needs it
- Automatic fallback to the standard method if streaming is unavailable, with a switch in Settings → Writing style

## 5.5
- Text appears almost instantly after ✓: speech is sent while you pause, and reused if you stop there
- Piece size adapts to the free Gemini limit, so requests are never throttled
- Punctuation pass uses a faster model and never waits more than 1.5 seconds
- In-app update screen powered by GitHub Releases

## 5.4
- Forced updates from GitHub Releases
- Signing key moved out of the source code

## 5.3
- Stats reset every 30 days

## 5.2
- The whole app in Bangla or English, chosen on first launch

## 5.1
- Default model `gemini-3.6-flash`, with free models checked in the background
- New appearance defaults and help for "Allow restricted settings"

## 5.0
- New design: Home, History and Settings with pages
- Automatic free Gemini model selection
- Compressed uploads, silence trimming, parallel pieces, connection warm-up
- History with offline recordings that can be sent again
- Punctuation pass across pieces

## 4.x
- Floating mic without Accessibility, with ✕ and ✓
- Auto-hide into the screen edge with a small tab
- Three output languages: Bangla + English, Bangla, English

## 1.0 – 3.0
- First versions: Accessibility bubble, then a voice keyboard experiment
