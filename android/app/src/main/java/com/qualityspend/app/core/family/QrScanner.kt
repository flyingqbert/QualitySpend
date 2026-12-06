package com.qualityspend.app.core.family

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/** What the QR scanner returned. */
sealed interface QrScanOutcome {
    /** The QR's text (an invite link, or anything else: the caller checks it). */
    data class Scanned(val text: String) : QrScanOutcome
    /** The person closed the scanner. */
    data object Cancelled : QrScanOutcome
    /** The scanner isn't available (no Play services, module not installed yet, …). */
    data object Unavailable : QrScanOutcome
}

/**
 * Google's code scanner (Play services UI): no camera permission, the scanner's own screen. Returns a function that
 * opens it for QR codes only and reports one [QrScanOutcome].
 */
@Composable
fun rememberQrScanner(onResult: (QrScanOutcome) -> Unit): () -> Unit {
    val context = LocalContext.current
    val callback by rememberUpdatedState(onResult)
    return remember(context) {
        {
            val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
            val scanner = GmsBarcodeScanning.getClient(context, options)
            scanner.startScan()
                .addOnSuccessListener { code -> callback(code.rawValue?.let { QrScanOutcome.Scanned(it) } ?: QrScanOutcome.Unavailable) }
                .addOnCanceledListener { callback(QrScanOutcome.Cancelled) }
                .addOnFailureListener { e ->
                    // The scanner module may still be downloading: ask Play services for it so the next tap works.
                    if (e is MlKitException && e.errorCode == MlKitException.UNAVAILABLE) {
                        ModuleInstall.getClient(context).installModules(
                            com.google.android.gms.common.moduleinstall.ModuleInstallRequest.newBuilder().addApi(scanner).build(),
                        )
                    }
                    callback(QrScanOutcome.Unavailable)
                }
        }
    }
}
