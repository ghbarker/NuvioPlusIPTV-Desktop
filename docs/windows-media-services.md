# Windows media services

NuTube and Music use the official YouTube embedded player for playback. The
Windows app can use the YouTube Data API for native search, regional music
discovery, account libraries and playlist actions. Enable the YouTube Data API
in a Google Cloud project and enter its API key in NuTube settings. For account
actions, create a **Desktop app** OAuth client in that project and enter its
client ID and secret. Configure the consent screen and authorized test users
or complete Google's verification as appropriate. Add an account in the app
and finish consent in the system browser. Each Windows profile keeps its own
authorizations, protected by Windows. They are excluded from profile sharing.

Search and suggestions consume the project's quota. Autoplay suggestions are
search results based on the current title or artist. They are not YouTube's
private recommendation feed. Google determines playback quality and available
captions in its player. The app passes caption preferences to the embed and
uses the chosen region for Data API searches and music charts. The official
embed does not expose frame thumbnails for a custom seek preview or a working
quality setter. YouTube controls remain available in the player.

Google's API does not provide general offline video downloads, Watch Later
access or viewing history. The app's own Continue Watching history is local
to the profile. Use the provider's supported offline features for its videos.
The API authorization does not automatically sign the embedded player into
the same Google account.

Music also supports user-supplied direct internet radio streams, Navidrome,
WebDAV and local files. Live radio URLs stay encrypted on this device and are
not downloaded. Direct streams that require unsupported redirects or special
headers may not play. Last.fm scrobbling requires a registered Last.fm API
key and shared secret. Configure these under Music integrations, connect the
account and explicitly enable scrobbling. Listening thresholds apply to both
local playback and visible online music playback.

Official references

- https://developers.google.com/youtube/data/guides/authentication
- https://developers.google.com/identity/protocols/oauth2/native-app
- https://developers.google.com/youtube/iframe_api_reference
- https://developers.google.com/youtube/terms/developer-policies
