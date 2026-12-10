package io.github.mothlight.crash

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Process
import android.util.AtomicFile
import android.util.Base64
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val androidExitReceiptLock = Any()

/**
 * On Android 11+, read at most 32 recent system records for this package and exact current
 * process. Returns the latest exit only if it is reportable, no more than 24 hours old, and
 * newer than the existing on-device receipt. Run this explicitly from a surviving app.
 *
 * Only a timestamp receipt is written to app-private, non-backed-up storage. This is an
 * at-most-once observation: interruption after claiming a record can prevent its UI from
 * appearing. No trace, description, process identifier, or log data enters the report.
 */
suspend fun consumePreviousAndroidProcessExit(context: Context): AndroidProcessExitOutcome {
    if (Build.VERSION.SDK_INT < 30) return AndroidProcessExitOutcome.Unavailable

    return withContext(Dispatchers.IO) {
        try {
            synchronized(androidExitReceiptLock) { readExitHistory(context) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            AndroidProcessExitOutcome.Unavailable
        } catch (_: RuntimeException) {
            AndroidProcessExitOutcome.Unavailable
        }
    }
}

@android.annotation.TargetApi(30)
private fun readExitHistory(context: Context): AndroidProcessExitOutcome {
    val app = context.applicationContext ?: context
    val manager = app.getSystemService(Context.ACTIVITY_SERVICE)
    if (manager !is ActivityManager) return AndroidProcessExitOutcome.Unavailable
    val name = Application.getProcessName().orEmpty()
    if (name.isBlank()) return AndroidProcessExitOutcome.Unavailable
    val uid = Process.myUid()
    val records = manager.getHistoricalProcessExitReasons(app.packageName, 0, ANDROID_EXIT_LIMIT)
        .take(ANDROID_EXIT_LIMIT)
        .filter { it.packageUid == app.applicationInfo.uid && it.realUid == uid }
        .map { AndroidExitRecord(it.processName.orEmpty(), it.timestamp, reasonCategory(it.reason)) }

    val nameHash = MessageDigest.getInstance("SHA-256").digest(name.encodeToByteArray())
    val encodedName = Base64.encodeToString(nameHash, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    val receiptDirectory = app.noBackupFilesDir ?: return AndroidProcessExitOutcome.Unavailable
    val receipt = AtomicFile(File(receiptDirectory, "mothlight-exit-$encodedName"))
    return observeAndroidProcessExit(
        name,
        System.currentTimeMillis(),
        records,
        { readExitReceipt(receipt) },
        { writeExitReceipt(receipt, it) },
    )
}

@android.annotation.TargetApi(30)
private fun reasonCategory(reason: Int): AndroidExitCategory = when (reason) {
    ApplicationExitInfo.REASON_CRASH -> AndroidExitCategory.JavaCrash
    ApplicationExitInfo.REASON_CRASH_NATIVE -> AndroidExitCategory.NativeCrash
    ApplicationExitInfo.REASON_ANR -> AndroidExitCategory.AppNotResponding
    ApplicationExitInfo.REASON_LOW_MEMORY -> AndroidExitCategory.LowMemory
    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> AndroidExitCategory.ExcessiveResourceUsage
    else -> AndroidExitCategory.NotReportable
}

private fun readExitReceipt(file: AtomicFile): Long = try {
    DataInputStream(file.openRead()).use { it.readLong() }
} catch (missing: FileNotFoundException) {
    if (file.baseFile.exists()) throw missing
    0L
}

private fun writeExitReceipt(file: AtomicFile, timestampMillis: Long): Boolean {
    val output = file.startWrite()
    try {
        DataOutputStream(output).writeLong(timestampMillis)
        file.finishWrite(output)
    } catch (failure: Exception) {
        file.failWrite(output)
        throw failure
    }
    // AtomicFile can log, rather than throw, on rename failure. Verify before returning a report.
    return readExitReceipt(file) == timestampMillis
}
