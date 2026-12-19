package com.bpak.vpn.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.Camera
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.LinearLayout
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Camera-based QR scanning plus QR decoding from a picked image. */
class QrScannerActivity : Activity(), SurfaceHolder.Callback, Camera.PreviewCallback {
    private lateinit var surface: SurfaceView
    private lateinit var status: android.widget.TextView
    private var camera: Camera? = null
    private val reader = MultiFormatReader()
    private val decoding = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor()
    private val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(com.google.zxing.BarcodeFormat.QR_CODE))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.resolve(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.current.background)
        }
        status = body("Point the camera at a VPN QR code", 14f).apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        root.addView(status)
        surface = SurfaceView(this)
        root.addView(surface, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(row(
            secondaryButton("Import QR image") {
                val intent = Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*" }
                @Suppress("DEPRECATION")
                startActivityForResult(intent, 1)
            },
            secondaryButton("Cancel") { finish() }
        ))
        setContentView(root)
        surface.holder.addCallback(this)
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 2)
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            status.text = "Camera permission denied — use 'Import QR image' instead"
            return
        }
        try {
            camera = Camera.open()
            camera?.setPreviewDisplay(holder)
            camera?.setPreviewCallback(this)
            camera?.startPreview()
        } catch (e: Exception) {
            status.text = "Camera unavailable: ${e.javaClass.simpleName}. Use 'Import QR image'."
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        camera?.setPreviewCallback(null)
        camera?.stopPreview()
        camera?.release()
        camera = null
    }

    override fun onPreviewFrame(data: ByteArray, camera: Camera) {
        if (!decoding.compareAndSet(false, true)) return
        val size = camera.parameters.previewSize
        executor.submit {
            try {
                val source = PlanarYUVLuminanceSource(data, size.width, size.height, 0, 0, size.width, size.height, false)
                val result = reader.decode(BinaryBitmap(HybridBinarizer(source)), hints)
                deliver(result.text)
            } catch (e: Exception) {
                // No QR code in this frame; keep scanning.
            } finally {
                decoding.set(false)
                reader.reset()
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 1 || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        executor.submit {
            try {
                val bitmap = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                    ?: throw IllegalArgumentException("Cannot read image")
                val scaled = if (bitmap.width > 1200) {
                    val factor = 1200f / bitmap.width
                    Bitmap.createScaledBitmap(bitmap, 1200, (bitmap.height * factor).toInt(), true)
                } else bitmap
                val pixels = IntArray(scaled.width * scaled.height)
                scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
                val source = RGBLuminanceSource(scaled.width, scaled.height, pixels)
                val result = reader.decode(BinaryBitmap(HybridBinarizer(source)), hints)
                deliver(result.text)
            } catch (e: Exception) {
                runOnUiThread { status.text = "No QR code found in that image" }
            }
        }
    }

    private fun deliver(text: String) {
        runOnUiThread {
            setResult(RESULT_OK, Intent().putExtra("scan_result", text))
            finish()
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
