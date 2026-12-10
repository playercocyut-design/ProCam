
package com.agung.camera

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.Button
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var btnCapture: Button
    private lateinit var btnSwitch: Button

    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null

    private var lensFacing =
        CameraSelector.LENS_FACING_BACK

    private lateinit var cameraExecutor: ExecutorService
    private lateinit var scaleDetector: ScaleGestureDetector

    private var pinchUsed = false

    companion object {
        private const val PERMISSION_REQUEST = 100
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContentView(R.layout.activity_main)

        previewView = findViewById(R.id.previewView)
        btnCapture = findViewById(R.id.btnCapture)
        btnSwitch = findViewById(R.id.btnSwitch)

        cameraExecutor = Executors.newSingleThreadExecutor()

        previewView.implementationMode =
            PreviewView.ImplementationMode.COMPATIBLE

        setupZoomAndFocus()

        btnCapture.setOnClickListener {
            takePhoto()
        }

        btnSwitch.setOnClickListener {
            switchCamera()
        }

        if (allPermissionsGranted()) {
            startCamera()
        } else {
            requestCameraPermissions()
        }
    }

    private fun requiredPermissions(): Array<String> {

        val permissions = mutableListOf(
            Manifest.permission.CAMERA
        )

        if (Build.VERSION.SDK_INT <= 28) {
            permissions.add(
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            )
        }

        return permissions.toTypedArray()
    }

    private fun allPermissionsGranted(): Boolean {
        return requiredPermissions().all {
            ContextCompat.checkSelfPermission(
                this,
                it
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestCameraPermissions() {
        requestPermissions(
            requiredPermissions(),
            PERMISSION_REQUEST
        )
    }

    @Deprecated("Using compatibility permission callback")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            grantResults
        )

        if (requestCode == PERMISSION_REQUEST) {
            if (allPermissionsGranted()) {
                startCamera()
            } else {
                Toast.makeText(
                    this,
                    "Izin kamera diperlukan untuk menggunakan aplikasi.",
                    Toast.LENGTH_LONG
                ).show()

                finish()
            }
        }
    }

    private fun startCamera() {

        val future = ProcessCameraProvider.getInstance(this)

        future.addListener({

            try {
                cameraProvider = future.get()
                bindCamera()

            } catch (e: Exception) {

                Toast.makeText(
                    this,
                    "Gagal membuka kamera: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }

        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCamera() {

        val provider = cameraProvider ?: return

        try {

            val selector = CameraSelector.Builder()
                .requireLensFacing(lensFacing)
                .build()

            if (!provider.hasCamera(selector)) {

                if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
                    lensFacing = CameraSelector.LENS_FACING_BACK

                    Toast.makeText(
                        this,
                        "Kamera depan tidak tersedia.",
                        Toast.LENGTH_SHORT
                    ).show()

                    bindCamera()
                    return
                }

                Toast.makeText(
                    this,
                    "Kamera tidak tersedia.",
                    Toast.LENGTH_LONG
                ).show()

                return
            }

            provider.unbindAll()

            val preview = Preview.Builder()
                .build()
                .also {
                    it.surfaceProvider =
                        previewView.surfaceProvider
                }

            imageCapture = ImageCapture.Builder()
                .setCaptureMode(
                    ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                )
                .setFlashMode(ImageCapture.FLASH_MODE_OFF)
                .build()

            camera = provider.bindToLifecycle(
                this,
                selector,
                preview,
                imageCapture
            )

        } catch (e: Exception) {

            Toast.makeText(
                this,
                "Kamera gagal dijalankan: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun switchCamera() {

        lensFacing =
            if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                CameraSelector.LENS_FACING_FRONT
            } else {
                CameraSelector.LENS_FACING_BACK
            }

        bindCamera()
    }

    private fun setupZoomAndFocus() {

        scaleDetector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {

                override fun onScaleBegin(
                    detector: ScaleGestureDetector
                ): Boolean {
                    pinchUsed = true
                    return true
                }

                override fun onScale(
                    detector: ScaleGestureDetector
                ): Boolean {

                    val zoomState =
                        camera?.cameraInfo?.zoomState?.value
                            ?: return true

                    val newZoom =
                        zoomState.zoomRatio * detector.scaleFactor

                    val safeZoom = max(
                        zoomState.minZoomRatio,
                        min(
                            newZoom,
                            zoomState.maxZoomRatio
                        )
                    )

                    camera?.cameraControl?.setZoomRatio(safeZoom)

                    return true
                }
            }
        )

        previewView.setOnTouchListener { _, event ->

            scaleDetector.onTouchEvent(event)

            if (event.action == MotionEvent.ACTION_DOWN) {
                pinchUsed = false
            }

            if (
                event.action == MotionEvent.ACTION_UP &&
                event.pointerCount == 1 &&
                !pinchUsed
            ) {
                focusAt(event.x, event.y)
            }

            true
        }
    }

    private fun focusAt(x: Float, y: Float) {

        val point =
            previewView.meteringPointFactory.createPoint(x, y)

        val action = FocusMeteringAction.Builder(point)
            .setAutoCancelDuration(3, TimeUnit.SECONDS)
            .build()

        camera?.cameraControl?.startFocusAndMetering(action)
    }

    private fun takePhoto() {

        val capture = imageCapture ?: return

        btnCapture.isEnabled = false

        val fileName = "AGUNG_" +
            SimpleDateFormat(
                "yyyyMMdd_HHmmss",
                Locale.US
            ).format(Date()) +
            ".jpg"

        val contentValues = ContentValues().apply {

            put(
                MediaStore.Images.Media.DISPLAY_NAME,
                fileName
            )

            put(
                MediaStore.Images.Media.MIME_TYPE,
                "image/jpeg"
            )

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {

                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES +
                        "/AgungCamera"
                )
            }
        }

        val outputOptions =
            ImageCapture.OutputFileOptions.Builder(
                contentResolver,
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                contentValues
            ).build()

        capture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(this),

            object : ImageCapture.OnImageSavedCallback {

                override fun onImageSaved(
                    outputFileResults:
                        ImageCapture.OutputFileResults
                ) {

                    btnCapture.isEnabled = true

                    Toast.makeText(
                        this@MainActivity,
                        "Foto berhasil disimpan!",
                        Toast.LENGTH_SHORT
                    ).show()
                }

                override fun onError(
                    exception: ImageCaptureException
                ) {

                    btnCapture.isEnabled = true

                    Toast.makeText(
                        this@MainActivity,
                        "Gagal mengambil foto: ${exception.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        )
    }

    override fun onDestroy() {
        super.onDestroy()

        cameraExecutor.shutdown()
    }
}
