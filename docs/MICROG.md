> **Draft.** This is a proposal for an issue on upstream microG
> ([microg/GmsCore](https://github.com/microg/GmsCore)). It hasn't been posted yet.
> Provisional changes for it may go in LjL's fork,
> [LjLies/GmsCore](https://github.com/LjLies/GmsCore).

# Relay Android Earthquake Alerts topics to apps that ask for them

## Background

Play Services receives Android Earthquake Alerts over its MCS connection to
`mtalk.google.com`. It doesn't register for them like a normal push client: it lists topics in
the `LoginRequest` itself, in a field microG's `mcs.proto` doesn't have yet:

```proto
repeated string topic = 29;
```

Each topic is `ea.<token>`, the token of a level-8 S2 cell (about 40 km wide): the device's own
cell plus three random decoy cells. Google publishes each alert to the topics of the cells it
affects. It arrives as a `DataMessageStanza` with `category=com.google.android.gms`,
`from=location.quake.ealert` and the alert in `raw_data` (a protobuf batch). Google's crisis
alerts (public alerts, SOS alerts) come on the same topics in the same format, with
`app_data` `gcms=crisisalerts`, `from=745476177629` and `persistent_id=CRISIS`.

This was worked out by [quake-alert-listener](https://github.com/Juanipis/quake-alert-listener)
and is used by [EarthPing](https://github.com/LjLies/EarthPing), an Android app that decodes
the alerts, estimates the local shaking and warns with a countdown. Both have received real
alerts. EarthPing currently opens its own MCS connection with its own anonymous checkin, so on a
microG phone there are two connections to Google.

## Proposal

microG would only carry the messages. It doesn't decode them, doesn't need the device's
location, and has no earthquake logic: the app picks the cells (including the decoys) and
decodes the alerts. More than one app can subscribe, for example one that warns and one that
notifies someone's contacts.

1. **Permission.** A new runtime permission declared by microG,
   `org.microg.gms.permission.EARTHQUAKE_ALERTS`, with `protectionLevel="dangerous"`, like
   `org.microg.gms.EXTENDED_ACCESS`. The app asks for it once; after that, subscribing needs no
   interaction. microG's optional "confirm new apps" dialog isn't involved.

2. **Subscribing.** The app sends an explicit broadcast to `com.google.android.gms`, action
   `org.microg.gms.ealert.SUBSCRIBE`, with:
   - `app`: a PendingIntent, to identify the caller, as for `c2dm.intent.REGISTER`;
   - `topics`: a string array. Each topic must match `ea\.[0-9a-f]{1,16}`, at most 8 per app.
     An empty array unsubscribes.

   The receiver requires the permission. microG stores the topics per package and forgets them
   when the app is uninstalled or the permission is revoked.

3. **Login.** The union of all apps' topics goes into field 29 of the `LoginRequest`. Topics are
   never changed within a connection: when they change, microG reconnects, at most once a
   minute. That's how EarthPing does it now.

4. **Delivery.** In `handleCloudMessage`, a message with `category=com.google.android.gms` that is
   an alert (`from=location.quake.ealert` or `from=745476177629`) is sent to every subscribed
   app that still holds the permission. It goes as an explicit broadcast, action
   `org.microg.gms.ealert.RECEIVE`, with:
   - `raw_data`;
   - `from`;
   - the persistent id;
   - the sent time;
   - the time microG received it.

   As with `wakeForDelivery`, the app is put on the temporary power allowlist. The app's
   receiver requires `com.google.android.c2dm.permission.SEND`, so only microG (or Play
   Services) can deliver to it.

   Today such a message would go to `handleAppMessage` with `com.google.android.gms` as the
   package. Nothing in microG handles it, and `getApp()` might return null there. Nobody
   subscribes to these topics yet, so it can't currently happen.

5. **Status.** Apps can open microG's Cloud Messaging screen
   (`org.microg.gms.settings.GCM_SETTINGS`) to show the connection state. That screen could
   also list each app's topic subscriptions.

## Privacy

- **Who sees the cells.** microG never sees a location, only cell tokens chosen by the app.
  Google sees the cells under microG's checkin identity. If the user is signed in, that
  identity is linked to their account, as with Play Services. The decoys blur which cell is
  the real one.
- **Between apps.** A message doesn't say which topic it came through, so microG can't route
  an alert only to the app that subscribed to that cell. Every subscribed app gets every alert,
  so one app could infer another app's cells. The runtime permission covers this. microG could
  also require subscribers to hold `ACCESS_COARSE_LOCATION`, so that no app learns more than it
  could already know.

## Size

This means a proto field, a small table of subscriptions, one receiver, the login change and
one branch in `handleCloudMessage`. I'd estimate 200–300 lines, without UI.

Before writing it, I'd like to know whether this approach is acceptable, especially the
permission and adding topics to microG's own login.
