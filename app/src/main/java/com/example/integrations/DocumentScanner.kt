package com.example.integrations

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult

/**
 * Document scanning through Google's ML Kit scanner (Play services). It finds the page edges,
 * lets the person adjust the crop, flattens the perspective and offers clean-up filters, all on
 * the device. The scanned pages come back as JPEG images.
 */
object DocumentScanner {
    const val MAX_PAGES = 20

    fun options(): GmsDocumentScannerOptions = GmsDocumentScannerOptions.Builder()
        .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
        .setGalleryImportAllowed(true)
        .setPageLimit(MAX_PAGES)
        .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
        .build()

    fun pagesFrom(result: GmsDocumentScanningResult?): List<Uri> =
        result?.pages.orEmpty().map { it.imageUri }

    internal fun Context.findActivity(): Activity? {
        var ctx: Context? = this
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }
}

/**
 * Returns a function that opens the scanner. [onPages] gets the page images in order;
 * [onError] gets a message to show when the scanner can't start (for example on a phone
 * without Google Play services). Cancelling the scanner calls neither.
 */
@Composable
fun rememberDocumentScanner(
    onPages: (List<Uri>) -> Unit,
    onError: (String) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val currentOnPages = rememberUpdatedState(onPages)
    val currentOnError = rememberUpdatedState(onError)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val pages = DocumentScanner.pagesFrom(GmsDocumentScanningResult.fromActivityResultIntent(result.data))
            if (pages.isNotEmpty()) currentOnPages.value(pages)
        }
    }
    return {
        val activity = with(DocumentScanner) { context.findActivity() }
        if (activity == null) {
            currentOnError.value("Scanner needs an open screen to start.")
        } else {
            GmsDocumentScanning.getClient(DocumentScanner.options())
                .getStartScanIntent(activity)
                .addOnSuccessListener { sender -> launcher.launch(IntentSenderRequest.Builder(sender).build()) }
                .addOnFailureListener { err ->
                    currentOnError.value(
                        "Couldn't open the document scanner: ${err.localizedMessage ?: "Google Play services is needed."}"
                    )
                }
        }
    }
}
