import io.github.mothlight.Mothlight
import io.github.mothlight.RoomSubscriptionKind
import io.github.mothlight.RoomSubscriptionStatus
import io.github.mothlight.rxjava2.observeRoomSubscription as observeRx2
import io.github.mothlight.rxjava3.observeRoomSubscription as observeRx3
import io.reactivex.Observable
import io.reactivex.rxjava3.core.Flowable

fun main() {
    val mothlight = Mothlight()
    mothlight.setEnabled(true)
    mothlight.startup.mark("consumer-ready", 1)
    check(mothlight.startup.spans.value.single().stage == "consumer-ready")
    check(Observable.just(2).observeRx2(mothlight, "RxJava 2").blockingLast() == 2)
    check(Flowable.just(3).observeRx3(mothlight, "RxJava 3").blockingLast() == 3)
    val subscriptions = mothlight.roomSubscriptions.snapshot.value.records
    check(subscriptions.map { it.kind }.toSet() == setOf(RoomSubscriptionKind.RxObservable, RoomSubscriptionKind.RxFlowable))
    check(subscriptions.all { it.status == RoomSubscriptionStatus.Completed && it.emissions == 1L })
}
