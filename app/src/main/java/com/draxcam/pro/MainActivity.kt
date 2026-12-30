@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class, androidx.camera.camera2.interop.ExperimentalCamera2Interop::class])
package com.draxcam.pro

import android.Manifest
import android.annotation.SuppressLint
import android.content.*
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.*
import androidx.camera.extensions.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.media3.effect.Media3Effect
import androidx.camera.video.*
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.media3.effect.RgbMatrix
import java.util.concurrent.Executors
import kotlin.math.pow

class MainActivity : ComponentActivity() {
    private val cyan = Color.parseColor("#00E5FF")
    private val io = Executors.newSingleThreadExecutor()
    private val main by lazy { ContextCompat.getMainExecutor(this) }
    private lateinit var provider: ProcessCameraProvider
    private lateinit var ext: ExtensionsManager
    private lateinit var view: PreviewView
    private lateinit var modes: LinearLayout
    private lateinit var filters: LinearLayout
    private lateinit var filterBox: View
    private lateinit var shutter: View
    private lateinit var lensBtn: TextView
    private lateinit var flashBtn: TextView
    private lateinit var timerBtn: TextView
    private lateinit var resBtn: TextView
    private lateinit var zoomBar: SeekBar
    private lateinit var thumb: ImageView
    private var camera: Camera? = null
    private var photo: ImageCapture? = null
    private var video: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var effect: Media3Effect? = null
    private var lens = 0
    private var mode = "Foto"
    private var flash = 0
    private var timer = 0
    private var quality = 0
    private var filter = 0
    private var strength = 1f
    private var counting = false
    private var last: Pair<Uri, String>? = null
    @Volatile private var gl = FloatArray(16)

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (granted(Manifest.permission.CAMERA)) start() else finish()
    }
    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun label(s: String, click: () -> Unit) = TextView(this).apply {
        text = s; setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER
        setPadding(dp(12), dp(10), dp(12), dp(10)); setOnClickListener { if (recording == null && !counting) click() }
    }
    private fun circle(c: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c); setStroke(dp(4), cyan) }
    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER }
    private fun scroll(v: View) = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(v) }
    private fun slider(start: Int, change: (Int) -> Unit) = SeekBar(this).apply {
        max = 100; progress = start
        progressTintList = android.content.res.ColorStateList.valueOf(cyan); thumbTintList = progressTintList
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) { if (user) change(p) }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildUi(); updateMatrix()
        ask.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildUi() {
        view = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
        val top = row()
        flashBtn = label("⚡ Off") { flash = (flash + 1) % 4; applyFlash() }
        timerBtn = label("⏱ 0") { timer = when (timer) { 0 -> 3; 3 -> 10; else -> 0 }; timerBtn.text = "⏱ $timer" }
        resBtn = label("MAX") { if (mode == "Video") { quality++; bind() } }
        lensBtn = label("⟳") { lens = (lens + 1) % provider.availableCameraInfos.size; quality = 0; bind() }
        listOf(flashBtn, timerBtn, resBtn, lensBtn).forEach { top.addView(it) }

        zoomBar = slider(0) { p ->
            camera?.let { c -> c.cameraInfo.zoomState.value?.let { z ->
                val top10 = minOf(z.maxZoomRatio, 10f)
                c.cameraControl.setZoomRatio(z.minZoomRatio * (top10 / z.minZoomRatio).pow(p / 100f))
            } }
        }
        filters = row()
        Filters.names.forEachIndexed { i, n ->
            filters.addView(TextView(this).apply {
                text = n; setTextColor(if (i == 0) cyan else Color.WHITE); setPadding(dp(10), dp(8), dp(10), dp(8))
                setOnClickListener {
                    filter = i; updateMatrix()
                    for (j in 0 until filters.childCount) (filters.getChildAt(j) as TextView).setTextColor(if (j == i) cyan else Color.WHITE)
                }
            })
        }
        filterBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(slider(100) { strength = it / 100f; updateMatrix() })
            addView(scroll(filters))
        }
        modes = row()
        thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(Color.DKGRAY)
            setOnClickListener { last?.let { (u, type) ->
                runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
            } }
        }
        shutter = View(this).apply { background = circle(Color.WHITE); setOnClickListener { shoot() } }
        val bar = FrameLayout(this).apply {
            addView(thumb, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER_VERTICAL or Gravity.START).apply { marginStart = dp(32) })
            addView(shutter, FrameLayout.LayoutParams(dp(76), dp(76), Gravity.CENTER))
        }
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(0x99000000.toInt())
            addView(zoomBar); addView(filterBox); addView(scroll(modes).apply { isFillViewport = true })
            addView(bar, LinearLayout.LayoutParams(-1, dp(100)))
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK); fitsSystemWindows = true
            addView(view); addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        })

        val pinch = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                camera?.let { c -> c.cameraInfo.zoomState.value?.let {
                    c.cameraControl.setZoomRatio((it.zoomRatio * d.scaleFactor).coerceIn(it.minZoomRatio, minOf(it.maxZoomRatio, 10f)))
                } }
                return true
            }
        })
        val tap = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(view.meteringPointFactory.createPoint(e.x, e.y)).build())
                return true
            }
            override fun onFling(a: MotionEvent?, b: MotionEvent, vx: Float, vy: Float): Boolean {
                if (recording == null && !counting && kotlin.math.abs(vx) > kotlin.math.abs(vy)) { mode = if (vx < 0) "Video" else "Foto"; bind() }
                return true
            }
        })
        view.setOnTouchListener { _, e -> pinch.onTouchEvent(e); if (!pinch.isInProgress) tap.onTouchEvent(e); true }
    }

    private fun updateMatrix() {
        val m = Filters.matrix(filter, strength)
        val out = FloatArray(16); out[15] = 1f
        for (r in 0..2) for (c in 0..3) out[c * 4 + r] = m[r * 4 + c]
        gl = out
    }

    private fun start() {
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({
            provider = f.get()
            val e = ExtensionsManager.getInstanceAsync(this, provider)
            e.addListener({ ext = e.get(); bind() }, main)
        }, main)
    }

    private fun bind() {
        if (!::ext.isInitialized) return
        val info = provider.availableCameraInfos[lens]
        var selector = info.cameraSelector
        val extras = linkedMapOf("Noche" to ExtensionMode.NIGHT, "Retrato" to ExtensionMode.BOKEH, "HDR" to ExtensionMode.HDR)
            .filterValues { ext.isExtensionAvailable(info.cameraSelector, it) }
        if (mode !in extras && mode != "Video") mode = "Foto"
        modes.removeAllViews()
        (extras.keys + listOf("Foto", "Video")).forEach { n ->
            modes.addView(label(n) { mode = n; bind() }.apply { if (n == mode) setTextColor(cyan) })
        }
        val c2 = Camera2CameraInfo.from(info)
        val mm = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        val front = info.lensFacing == CameraSelector.LENS_FACING_FRONT
        lensBtn.text = "⟳ ${if (front) "Frontal" else "Trasera"} ${mm ?: ""}mm"

        provider.unbindAll(); effect?.close(); effect = null; photo = null; video = null
        val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
        val group = UseCaseGroup.Builder().addUseCase(preview)
        if (mode in extras) selector = ext.getExtensionEnabledCameraSelector(selector, extras.getValue(mode))
        if (mode == "Video") {
            val caps = Recorder.getVideoCapabilities(info)
            val list = caps.getSupportedQualities(DynamicRange.SDR)
            val q = if (list.isEmpty()) Quality.HIGHEST else list[quality % list.size]
            resBtn.text = when (q) { Quality.UHD -> "4K"; Quality.FHD -> "1080p"; Quality.HD -> "720p"; Quality.SD -> "480p"; else -> "MAX" }
            val rec = Recorder.Builder().setQualitySelector(QualitySelector.from(q)).build()
            video = VideoCapture.Builder(rec).setVideoStabilizationEnabled(caps.isStabilizationSupported).build()
            group.addUseCase(video!!)
        } else {
            resBtn.text = "MAX"
            val res = ResolutionSelector.Builder()
                .setAllowedResolutionMode(ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE)
                .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY).build()
            photo = ImageCapture.Builder().setResolutionSelector(res).setJpegQuality(100)
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build()
            group.addUseCase(photo!!)
        }
        // Las extensiones del fabricante no admiten filtros GL
        filterBox.visibility = if (mode in extras) View.GONE else View.VISIBLE
        if (mode !in extras) {
            val targets = if (mode == "Video") CameraEffect.PREVIEW or CameraEffect.VIDEO_CAPTURE else CameraEffect.PREVIEW
            effect = Media3Effect(this, targets, main) { toast("Error de filtro") }.also {
                it.setEffects(listOf(RgbMatrix { _, _ -> gl }))
                group.addEffect(it)
            }
        }
        shutter.background = circle(if (mode == "Video") Color.RED else Color.WHITE)
        try {
            camera = provider.bindToLifecycle(this, selector, group.build())
            zoomBar.progress = 0
            flashBtn.visibility = if (info.hasFlashUnit()) View.VISIBLE else View.GONE
            applyFlash()
        } catch (e: Exception) { camera = null; toast("Modo no soportado en esta cámara") }
    }

    private fun applyFlash() {
        flashBtn.text = "⚡ " + listOf("Off", "On", "Auto", "Linterna")[flash]
        photo?.flashMode = when (flash) { 1 -> ImageCapture.FLASH_MODE_ON; 2 -> ImageCapture.FLASH_MODE_AUTO; else -> ImageCapture.FLASH_MODE_OFF }
        camera?.cameraControl?.enableTorch(flash == 3 || (flash == 1 && mode == "Video"))
    }

    private fun values(type: String, dir: String) = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "DraxCam_${System.currentTimeMillis()}")
        put(MediaStore.MediaColumns.MIME_TYPE, type)
        put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/DraxCam")
    }

    private fun saved(u: Uri, type: String) = runOnUiThread {
        last = u to type
        io.execute {
            val t = runCatching { contentResolver.loadThumbnail(u, android.util.Size(200, 200), null) }.getOrNull()
            runOnUiThread { thumb.setImageBitmap(t) }
        }
    }

    private fun shoot() {
        if (camera == null || counting) return
        if (recording != null) { recording?.stop(); recording = null; return }
        counting = true
        Handler(Looper.getMainLooper()).postDelayed({
            counting = false
            if (!isDestroyed) { if (mode == "Video") record() else take() }
        }, timer * 1000L)
    }

    @SuppressLint("MissingPermission")
    private fun record() {
        val v = video ?: return
        val out = MediaStoreOutputOptions.Builder(contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(values("video/mp4", "Movies")).build()
        var pending = v.output.prepareRecording(this, out)
        if (granted(Manifest.permission.RECORD_AUDIO)) pending = pending.withAudioEnabled()
        recording = pending.start(main) { ev ->
            if (ev is VideoRecordEvent.Start) shutter.alpha = .5f
            if (ev is VideoRecordEvent.Finalize) {
                shutter.alpha = 1f; recording = null
                if (!ev.hasError()) saved(ev.outputResults.outputUri, "video/mp4") else toast("Error ${ev.error} al grabar")
            }
        }
    }

    private fun take() {
        val cap = photo ?: return
        val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val plain = filterBox.visibility != View.VISIBLE || filter == 0 || strength == 0f
        if (plain) {
            val out = ImageCapture.OutputFileOptions.Builder(contentResolver, images, values("image/jpeg", "DCIM")).build()
            cap.takePicture(out, main, object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(r: ImageCapture.OutputFileResults) { r.savedUri?.let { saved(it, "image/jpeg") } }
                override fun onError(e: ImageCaptureException) = toast("No se pudo guardar")
            })
            return
        }
        val m = Filters.matrix(filter, strength)
        cap.takePicture(io, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                try {
                    val src = image.toBitmap()
                    val rot = Matrix().apply { postRotate(image.imageInfo.rotationDegrees.toFloat()) }
                    val turned = Bitmap.createBitmap(src, 0, 0, src.width, src.height, rot, true)
                    val result = Bitmap.createBitmap(turned.width, turned.height, Bitmap.Config.ARGB_8888)
                    val cm = FloatArray(20); cm[18] = 1f
                    for (r in 0..2) { for (c in 0..2) cm[r * 5 + c] = m[r * 4 + c]; cm[r * 5 + 4] = m[r * 4 + 3] * 255 }
                    Canvas(result).drawBitmap(turned, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(cm) })
                    val u = contentResolver.insert(images, values("image/jpeg", "DCIM"))!!
                    contentResolver.openOutputStream(u)!!.use { result.compress(Bitmap.CompressFormat.JPEG, 100, it) }
                    saved(u, "image/jpeg")
                } catch (e: Throwable) {
                    runOnUiThread { toast("Sin memoria o error al filtrar") }
                } finally { image.close() }
            }
            override fun onError(e: ImageCaptureException) { runOnUiThread { toast("No se pudo capturar") } }
        })
    }

    override fun onDestroy() { super.onDestroy(); effect?.close(); io.shutdown() }
}
