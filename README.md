# HSCD: Honor Share Compatible Driver

Lets a non-Honor Android phone (Samsung, Xiaomi, realme, OPPO, Huawei and others, Android 10+)
swap files with an Honor phone. The Honor phone installs nothing and just uses Honor Share.

Unofficial. Not made or endorsed by Honor.

**Status:** early work. Tested with an Honor X9d and a Redmi 14C: Honor to Redmi works since 1.1.
Redmi to Honor works since 1.2 or 1.3.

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

## HSCD TV
A separate app for Android TVs, made for the remote. Honor Share finds devices over Bluetooth, which
many TVs lack, so HSCD TV also shows a code to scan: it opens a page in the phone's browser that
sends files straight to the TV. Phones need no app for this. The TV and phone must be on the same
network, or the TV can make its own Wi-Fi. The page is plain HTTP with a random address that
changes each time the app starts, so use it on networks you trust. On TVs with Bluetooth, Honor
Share can be turned on too.

**Status:** not yet tried on a real TV.

## Building
Needs JDK 17+ and Android SDK platform 36. Run `./gradlew assembleRelease`, which builds
the phone app and the TV app. Signing is read from
`signing.properties` (`KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `SIGNING_KEY_ALIAS`,
`SIGNING_KEY_PASSWORD`). Never publish that file or the keystore.

## Credits
The transfer code comes from [CatShare](https://github.com/kmod-midori/CatShare) by Midori Kochiya,
MIT licence, see `LICENSE-CatShare`. Clawd is Anthropic's mascot.
