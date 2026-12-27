# Configuration

[← Back to README](../README.md)

API base URLs and API keys are injected as `BuildConfig` fields via the [Secrets Gradle Plugin](https://github.com/google/secrets-gradle-plugin):

| Key | Used by |
| --- | --- |
| `COUNTRY_SERVER_ENDPOINT` | `feature-country` |
| `DOORDASH_SERVER_ENDPOINT` | `feature-doordash` |
| `YELP_SERVER_ENDPOINT` | `feature-business` |
| `YELP_API_TOKEN` | `feature-business` (`AuthInterceptor`). A dev-only fallback, used only when the server sends no Yelp key with the session |
| `AUTH_API_BASE_URL`, `CHAT_RELAY_WS_URL` | `app` (debug builds) → `ServerConfig`: the relay server's REST base and WebSocket URL. They default to `http://10.0.2.2:8080/` and `ws://10.0.2.2:8080/ws` (a local server, seen from the emulator) in the committed `local.defaults.properties` |
| `STAGING_API_BASE_URL`, `STAGING_CHAT_RELAY_WS_URL`, `STAGING_SERVER_PINS`, `STAGING_CA_CERT` | `app` (staging builds): the server over TLS, its pinned keys, and a local test CA to trust. The URLs default to `https://10.0.2.2:8443/` and `wss://10.0.2.2:8443/ws`. See [TLS and certificate pinning](features/auth.md#tls-and-certificate-pinning) |
| `RELEASE_API_BASE_URL`, `RELEASE_CHAT_RELAY_WS_URL`, `RELEASE_SERVER_PINS` | `app` (release builds): the production server and its pinned keys. No defaults: a release build won't package without them. They can also come from Gradle properties (`-P…` or `ORG_GRADLE_PROJECT_…`, e.g. CI secrets) |
| `FIREBASE_APPLICATION_ID`, `FIREBASE_API_KEY`, `FIREBASE_PROJECT_ID`, `FIREBASE_SENDER_ID`, `HMS_APP_ID` | `app` → `core:push`. Optional: read from `local.properties` only. Without them the app builds without push. See [Chat push setup](features/chat.md#push-setup-optional) |
| `JPUSH_APPKEY`, `JPUSH_CHANNEL`, `XIAOMI_APPID`, `XIAOMI_APPKEY`, `OPPO_APPKEY`, `OPPO_APPID`, `OPPO_APPSECRET`, `VIVO_APPKEY`, `VIVO_APPID`, `HONOR_APPID`, `MEIZU_APPKEY`, `MEIZU_APPID` | `app` → `core:push` (JPush and its vendor channels for mainland China). Optional, from `local.properties` only. See [Push in mainland China](features/chat.md#push-in-mainland-china-jpush) |

Define them in a local, git-ignored `secrets.properties` (or `local.properties`) at the project root:

```properties
COUNTRY_SERVER_ENDPOINT=https://gist.githubusercontent.com/
DOORDASH_SERVER_ENDPOINT=https://your-doordash-api.example.com/
YELP_SERVER_ENDPOINT=https://api.yelp.com/v3/
YELP_API_TOKEN=your-yelp-fusion-api-key
```

`YELP_API_TOKEN` and the push keys are real credentials. Keep them only in the git-ignored properties file, never in source code. Chat and sign-in on the emulator need no setting: just start the local server (see [Running the server locally](../README.md#running-the-server-locally)).

## Permissions

The app declares these permissions:

- `INTERNET`
- `ACCESS_NETWORK_STATE`, also declared by `core:network` for `NetworkMonitor`
- `ACCESS_COARSE_LOCATION` and `ACCESS_FINE_LOCATION`
- `POST_NOTIFICATIONS`
- `USE_BIOMETRIC`, merged from `androidx.biometric`

When each one comes into play:

- **Notifications** (Android 13+) are requested the first time the chat's room list opens. Without them chat still works, but shows no notifications.
- **Location** is requested only when the user chooses "use my location" in the Business feature. If it is denied, the app shows a message and the user can type an address instead.
- **Fingerprint** is used only for fingerprint sign-in, after the user agrees to it (see [Auth](features/auth.md#fingerprint-sign-in)).
- **Plain `ws://` and `http://`** are allowed by debug builds only, to `10.0.2.2`, `localhost` and `127.0.0.1` (`app/src/debug/res/xml/network_security_config.xml`), so the app can reach a local server. Every other build refuses cleartext everywhere (`app/src/main/res/xml/network_security_config.xml`; Android would otherwise allow it below API 28), and staging and release builds also pin the server's keys. See [TLS and certificate pinning](features/auth.md#tls-and-certificate-pinning).
