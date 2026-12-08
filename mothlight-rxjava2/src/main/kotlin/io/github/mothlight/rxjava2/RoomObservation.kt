package io.github.mothlight.rxjava2

import io.reactivex.Flowable
import io.reactivex.Observable
import io.github.mothlight.Mothlight
import io.github.mothlight.RoomSubscriptionKind

/**
 * Observe each actual subscription to a Room Observable independently.
 * Pass a static diagnostic label; no emitted values or error messages are retained.
 */
fun <T : Any> Observable<T>.observeRoomSubscription(mothlight: Mothlight, label: String): Observable<T> =
    Observable.defer {
        val observation = mothlight.roomSubscriptions.begin(label, RoomSubscriptionKind.RxObservable)
        this.doOnNext { observation.emission() }
            .doOnComplete(observation::complete)
            .doOnError { observation.upstreamFailed() }
            .doOnDispose(observation::cancel)
    }

/** Observe a Room Flowable without adding demand or buffering emitted items. */
fun <T : Any> Flowable<T>.observeRoomSubscription(mothlight: Mothlight, label: String): Flowable<T> =
    Flowable.defer {
        val observation = mothlight.roomSubscriptions.begin(label, RoomSubscriptionKind.RxFlowable)
        this.doOnNext { observation.emission() }
            .doOnComplete(observation::complete)
            .doOnError { observation.upstreamFailed() }
            .doOnCancel(observation::cancel)
    }
