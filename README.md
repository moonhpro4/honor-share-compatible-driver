# HSCD: Honor Share Compatible Driver

Lets a non-Honor Android phone (Samsung, Xiaomi, realme, OPPO, Huawei and others, Android 10+)
swap files with an Honor phone. The Honor phone installs nothing and just uses Honor Share.

Unofficial. Not made or endorsed by Honor.

**Status:** early work. Tested with an Honor X9d and a Redmi 14C: Honor to Redmi works since 1.1.
Redmi to Honor failed in 1.1; 1.2 changes how it is offered and has not been confirmed yet.

## How it works
Honor Share supports the Mutual Transfer Alliance protocol used by Xiaomi, OPPO and vivo phones.
HSCD speaks that protocol: it announces the phone over Bluetooth, the sender passes over Wi-Fi Direct
details, and the file goes straight from phone to phone. No internet or account is involved.

## Setup
1. Install, choose a name (or keep the phone's own) and tap **Turn on Honor Share**.
2. Tap **Hide the "HSCD is on" notification** and switch it off. File notifications still arrive.
3. Tap **Keep HSCD running** if the phone tends to close background apps.

If a transfer fails, tap **Share problem report** (also in Settings). It shows which step failed.

Received files are saved in `Download/HSCD`.

## Building
Needs JDK 17+ and Android SDK platform 36. Run `./gradlew assembleRelease`. Signing is read from
`signing.properties` (`KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `SIGNING_KEY_ALIAS`,
`SIGNING_KEY_PASSWORD`). Never publish that file or the keystore.

## Credits
The transfer code comes from [CatShare](https://github.com/kmod-midori/CatShare) by Midori Kochiya,
MIT licence, see `LICENSE-CatShare`. Clawd is Anthropic's mascot.
