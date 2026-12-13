# URUMI 4.0

A local AI assistant for Android: Kotlin, Jetpack Compose and llama.cpp running Liquid AI LFM2.5-350M.

## Get the APK (from a phone)
1. Open the **Actions** tab, then the latest **Build APK** run.
2. Under **Artifacts**, download `urumi-debug-apk`, unzip it and install the APK.

The run also has a `device-test` job that installs the app on an emulator, downloads the real model and asks it a question.

## Repository secrets
Settings > Secrets and variables > Actions > New repository secret. Then run the workflow again.

| Secret | Value |
|---|---|
| `SUPABASE_URL` | Project URL |
| `SUPABASE_ANON_KEY` | anon or publishable key. Never the service-role key |
| `VT_VOICE_URL` | address of the vT Voice Worker, without `/tts` |
| `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` | optional, for a signed release APK |

In Supabase: Authentication > URL Configuration > Redirect URLs, add `urumi://auth-callback`.
Without the Supabase secrets the app runs without sign-in. Without `VT_VOICE_URL` voice is unavailable.

The vT Voice `/tts` endpoint takes no password, so anyone who knows its address can use your quota.
The address is therefore kept out of this repository, but it can still be read out of a built APK.

`debug.keystore` is a throwaway test key so that new builds install over old ones. Do not publish with it.

## Layout
- `core/`: plain Kotlin logic with unit tests (chat, memory, research, sign-in, voice, downloads, RAM planning)
- `app/`: Android screens, services and the llama.cpp bridge (`app/src/main/cpp`)

## Versions and licences
- Model: LiquidAI/LFM2.5-350M-GGUF Q4_0, revision bb7ee58 (LFM Open License)
- llama.cpp v1.1.1 (MIT)
- Devices: 64-bit ARM, Android 9 or newer
