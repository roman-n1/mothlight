# mothlight-rxjava3

Instrument subscriptions to a Room DAO's RxJava 3 Observable or Flowable.

**Targets:** Android and JVM 17+.

## Add it

Follow the [repository setup](../README.md#use-from-source), then add this to an Android or JVM source set dependencies:

```kotlin
implementation("io.github.roman-n1.mothlight:mothlight-rxjava3:1.0.0-beta.1")
```

## Use it

Wrap the DAO result before sharing the stream; leave your normal subscription
and disposal code intact:

```kotlin
import io.github.mothlight.rxjava3.observeRoomSubscription

val items = dao.observeItems()
    .observeRoomSubscription(mothlight, "ItemDao.observeItems")
```

Enable recording and register `roomSubscriptionsTool(mothlight)` if using the
Compose panel. Wrapping does not subscribe, request extra values or change
scheduling. The tool shows a static label, status and value count, not the
actual values. `Single`, `Maybe` and `Completable` are one-shot results and not
handled by this adapter.

**More:** [Room subscriptions, status and panel setup](../docs/room-subscriptions.md).
