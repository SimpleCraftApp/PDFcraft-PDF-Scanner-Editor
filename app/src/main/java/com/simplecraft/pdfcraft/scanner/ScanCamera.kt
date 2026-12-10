package com.simplecraft.pdfcraft.scanner

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Range
import android.util.Size
import android.view.*
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.simplecraft.pdfcraft.structural.MAX_IMAGE_BYTES
import com.simplecraft.pdfcraft.structural.reserve
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class ScanFlash { OFF, AUTO, ON }
internal data class CameraStatus(val ready: Boolean = false, val busy: Boolean = false, val issue: String? = null,
    val detection: Detection? = null, val frame: Size? = null, val torch: Boolean = false, val canFlash: Boolean = false,
    val bothLenses: Boolean = false, val exposure: Range<Int>? = null, val exposureIndex: Int = 0,
    val canZoom: Boolean = false, val canFocus: Boolean = false)

internal class ScanCamera(
    private val context: Context,
    val view: TextureView,
    private val state: (CameraStatus) -> Unit,
    private val onCapture: (File) -> Unit,
) : DefaultLifecycleObserver, TextureView.SurfaceTextureListener, AutoCloseable {
    private val manager = context.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("PDFcraft scanner").apply { start() }
    private val handler = Handler(thread.looper)
    private val callbacks = Executor { handler.post(it) }
    @Volatile private var resumed = false
    @Volatile private var disposed = false
    private var generation = 0
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var preview: Surface? = null
    private var analysis: ImageReader? = null
    private var jpeg: ImageReader? = null
    private var repeating: CaptureRequest.Builder? = null
    private var characteristics: CameraCharacteristics? = null
    private var front = false
    private var flash = ScanFlash.OFF
    private var zoom = 1f
    private var rotation = 0
    private var turns = 0
    private var sensor = 0
    private var cameraStatus = CameraStatus()
    private var imageSize: Size? = null
    private var automatic = false
    private var allowed = true
    private var mode = ScanMode.DOCUMENT
    private var tracker = BoundaryTracker()
    private var lastAnalysis = 0L
    private var latest: LumaFrame? = null
    private var lastCapture = 0L
    private var captureTimestamp = 0L

    init { view.surfaceTextureListener = this }

    override fun onResume(owner: LifecycleOwner) {
        resumed = true
        if (view.isAvailable) openCurrent()
    }
    override fun onPause(owner: LifecycleOwner) {
        resumed = false
        handler.post { release() }
    }
    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) { if (resumed) openCurrent() }
    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        val display = view.display?.rotation ?: Surface.ROTATION_0
        handler.post { updateRotation(display) }
    }
    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        if (disposed) return true
        handler.post { release(); surface.release() }
        return false
    }
    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    fun configure(mode: ScanMode, auto: Boolean, enabled: Boolean) {
        val display = view.display?.rotation ?: Surface.ROTATION_0
        handler.post {
            if (this.mode != mode) tracker = BoundaryTracker()
            this.mode = mode
            automatic = auto
            allowed = enabled
            if (display != rotation && characteristics != null) updateRotation(display)
        }
    }
    fun switchLens() {
        val texture = view.surfaceTexture ?: return
        val display = view.display?.rotation ?: Surface.ROTATION_0
        handler.post { if (cameraStatus.bothLenses) { front = !front; open(texture, display) } }
    }
    fun retry() { if (resumed && view.isAvailable) openCurrent() }
    fun capture() { handler.post { takePicture() } }

    fun setTorch(enable: Boolean) = mutate {
        if (cameraStatus.canFlash) cameraStatus = cameraStatus.copy(torch = enable)
    }
    fun setFlash(mode: ScanFlash) = mutate { flash = mode }
    fun setExposure(index: Int) = mutate {
        val range = cameraStatus.exposure
        if (range != null && index in range) cameraStatus = cameraStatus.copy(exposureIndex = index)
    }
    fun adjustZoom(by: Float) = mutate {
        val max = characteristics?.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
        zoom = (zoom * by).coerceIn(1f, max.coerceAtLeast(1f))
    }

    private fun mutate(change: () -> Unit) {
        handler.post {
            change()
            safely { applyRepeating() }
            emit()
        }
    }

    fun focus(x: Float, y: Float) {
        handler.post {
            val builder = repeating ?: return@post
            val active = characteristics ?: return@post
            val area = sensorCrop() ?: return@post
            if (x !in 0f..1f || y !in 0f..1f) return@post
            val p = Corner(x, y).rotate(-turns)
            val cx = area.left + (p.x * area.width()).roundToInt()
            val cy = area.top + (p.y * area.height()).roundToInt()
            val radius = minOf(area.width(), area.height()) / 12
            if (radius <= 1) return@post
            val rect = Rect((cx - radius).coerceIn(area.left, area.right - 1),
                (cy - radius).coerceIn(area.top, area.bottom - 1), (cx + radius).coerceIn(area.left + 1, area.right),
                (cy + radius).coerceIn(area.top + 1, area.bottom))
            if (rect.isEmpty) return@post
            val regions = arrayOf(MeteringRectangle(rect, MeteringRectangle.METERING_WEIGHT_MAX))
            safely {
                if ((active.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0) > 0)
                    builder.set(CaptureRequest.CONTROL_AE_REGIONS, regions)
                if (cameraStatus.canFocus) {
                    if ((active.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0) > 0)
                        builder.set(CaptureRequest.CONTROL_AF_REGIONS, regions)
                    builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                    session?.capture(builder.build(), null, handler)
                    builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
                }
                applyRepeating()
            }
        }
    }

    private fun openCurrent() {
        val texture = view.surfaceTexture ?: return
        val display = view.display?.rotation ?: Surface.ROTATION_0
        handler.post { if (camera == null && preview == null) open(texture, display) }
    }

    @SuppressLint("MissingPermission") // Check the runtime grant again immediately before opening.
    private fun open(texture: SurfaceTexture, display: Int) {
        release()
        if (!resumed || disposed || context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        val attempt = generation
        safely {
            val cameras = manager.cameraIdList.associateWith(manager::getCameraCharacteristics)
            val rear = cameras.entries.firstOrNull { it.value.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
            val selfie = cameras.entries.firstOrNull { it.value.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT }
            val selected = (if (front) selfie ?: rear else rear ?: selfie) ?: cameras.entries.firstOrNull()
                ?: return@safely errorState("No usable camera is available. You can still import images.")
            val info = selected.value
            characteristics = info
            front = info.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
            sensor = info.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
            val map = checkNotNull(info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP))
            val files = map.getOutputSizes(ImageFormat.JPEG).orEmpty()
            val surfaces = map.getOutputSizes(SurfaceTexture::class.java).orEmpty()
            val frames = map.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
            val dimensions = chooseStreams(surfaces.toList(), frames.toList(), files.toList())
                ?: return@safely errorState("The camera has no compatible preview and capture streams.")
            imageSize = dimensions.preview
            cameraStatus = CameraStatus(bothLenses = rear != null && selfie != null,
                canFlash = info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
                exposure = info.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)?.takeIf { it.lower < it.upper },
                canZoom = (info.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f) > 1f,
                canFocus = supportsFocus(info))
            updateRotation(display)
            texture.setDefaultBufferSize(dimensions.preview.width, dimensions.preview.height)
            val visual = Surface(texture).also { preview = it }
            val framesReader = ImageReader.newInstance(dimensions.analysis.width, dimensions.analysis.height,
                ImageFormat.YUV_420_888, 2).also { analysis = it }
            val photoReader = ImageReader.newInstance(dimensions.jpeg.width, dimensions.jpeg.height,
                ImageFormat.JPEG, 2).also { jpeg = it }
            framesReader.setOnImageAvailableListener({ readAnalysis(it) }, handler)
            photoReader.setOnImageAvailableListener({ readPicture(it) }, handler)
            manager.openCamera(selected.key, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    if (attempt != generation || !resumed) { device.close(); return }
                    camera = device
                    safely {
                        device.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                            listOf(visual, framesReader.surface, photoReader.surface).map(::OutputConfiguration), callbacks,
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(value: CameraCaptureSession) {
                                    if (attempt != generation || !resumed) { value.close(); return }
                                    session = value
                                    safely {
                                        repeating = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                            addTarget(visual)
                                            addTarget(framesReader.surface)
                                        }
                                        applyRepeating()
                                        cameraStatus = cameraStatus.copy(ready = true, issue = null)
                                        emit()
                                    }
                                }
                                override fun onConfigureFailed(value: CameraCaptureSession) {
                                    value.close()
                                    if (attempt == generation) errorState("Camera streams could not start. Retry or import images.")
                                }
                            }))
                    }
                }
                override fun onDisconnected(device: CameraDevice) {
                    device.close()
                    if (attempt == generation) errorState("The camera was interrupted. Retry when it is available.")
                }
                override fun onError(device: CameraDevice, error: Int) {
                    device.close()
                    if (attempt == generation) errorState("The camera is unavailable. Retry or import images.")
                }
            }, handler)
        }
    }

    private fun supportsFocus(info: CameraCharacteristics) =
        (info.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()).any {
            it == CaptureRequest.CONTROL_AF_MODE_AUTO || it == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
        }

    private fun sensorCrop(): Rect? {
        val active = characteristics?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return null
        val halfWidth = (active.width() / (zoom * 2f)).roundToInt().coerceAtLeast(1)
        val halfHeight = (active.height() / (zoom * 2f)).roundToInt().coerceAtLeast(1)
        return Rect(active.centerX() - halfWidth, active.centerY() - halfHeight,
            active.centerX() + halfWidth, active.centerY() + halfHeight)
    }

    private fun configureRequest(request: CaptureRequest.Builder, still: Boolean) {
        val info = characteristics ?: return
        val afModes = info.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
        request.set(CaptureRequest.CONTROL_AF_MODE, when {
            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE in afModes -> CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            CaptureRequest.CONTROL_AF_MODE_AUTO in afModes -> CaptureRequest.CONTROL_AF_MODE_AUTO
            else -> CaptureRequest.CONTROL_AF_MODE_OFF
        })
        val aeModes = info.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES) ?: intArrayOf()
        val ae = when {
            still && !cameraStatus.torch && cameraStatus.canFlash && flash == ScanFlash.AUTO -> CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH
            still && !cameraStatus.torch && cameraStatus.canFlash && flash == ScanFlash.ON -> CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH
            else -> CaptureRequest.CONTROL_AE_MODE_ON
        }
        request.set(CaptureRequest.CONTROL_AE_MODE, if (ae in aeModes) ae else CaptureRequest.CONTROL_AE_MODE_ON)
        if (cameraStatus.canFlash) request.set(CaptureRequest.FLASH_MODE,
            if (cameraStatus.torch) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
        if (cameraStatus.exposure != null) request.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, cameraStatus.exposureIndex)
        sensorCrop()?.let { request.set(CaptureRequest.SCALER_CROP_REGION, it) }
    }

    private fun applyRepeating() {
        val request = repeating ?: return
        configureRequest(request, false)
        session?.setRepeatingRequest(request.build(), null, handler)
    }

    private fun takePicture() {
        val live = camera ?: return
        val output = jpeg ?: return
        val captureSession = session ?: return
        if (!resumed || !allowed || !cameraStatus.ready || cameraStatus.busy ||
            SystemClock.elapsedRealtime() - lastCapture < 1250) return
        safely {
            reserve(context.cacheDir, MAX_IMAGE_BYTES)
            cameraStatus = cameraStatus.copy(busy = true, issue = null)
            emit()
            lastCapture = SystemClock.elapsedRealtime()
            captureTimestamp = 0
            val id = generation
            val request = live.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(output.surface)
                configureRequest(this, true)
                set(CaptureRequest.JPEG_ORIENTATION, turns * 90)
                set(CaptureRequest.JPEG_QUALITY, 95.toByte())
            }
            captureSession.capture(request.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureStarted(session: CameraCaptureSession, request: CaptureRequest,
                    timestamp: Long, frameNumber: Long) {
                    if (id == generation) captureTimestamp = timestamp
                }
                override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                    if (id == generation) captureError("Capture failed. Try again.")
                }
            }, handler)
            handler.postDelayed({
                if (id == generation && cameraStatus.busy && SystemClock.elapsedRealtime() - lastCapture >= 9_000)
                    captureError("The camera did not deliver an image. Try again.")
            }, 9_000)
        }
    }

    private fun readPicture(reader: ImageReader) {
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        image.use {
            if (!resumed || !cameraStatus.busy || (captureTimestamp > 0 && it.timestamp != captureTimestamp)) return
            var file: File? = null
            try {
                val bytes = it.planes[0].buffer
                require(bytes.remaining().toLong() in 1..MAX_IMAGE_BYTES)
                val directory = File(context.cacheDir, "scan-camera")
                require(directory.isDirectory || directory.mkdirs())
                val captured = File.createTempFile("capture-", ".part", directory).also { file = it }
                val block = ByteArray(64 * 1024)
                FileOutputStream(captured).use { output ->
                    while (bytes.hasRemaining()) {
                        val length = minOf(bytes.remaining(), block.size)
                        bytes.get(block, 0, length)
                        output.write(block, 0, length)
                    }
                    output.fd.sync()
                }
                tracker.captured(latest, cameraStatus.detection?.corners)
                cameraStatus = cameraStatus.copy(busy = false, detection = null)
                allowed = false
                emit()
                context.mainExecutor.execute {
                    if (disposed || !resumed) captured.delete() else onCapture(captured)
                }
                file = null
            } catch (_: Exception) { captureError("The camera image could not be saved.") }
            finally { file?.delete() }
        }
    }

    private fun readAnalysis(reader: ImageReader) {
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        val now = SystemClock.elapsedRealtime()
        val frame = image.use {
            if (!resumed || !allowed || cameraStatus.busy || now - lastAnalysis < 125) return
            lastAnalysis = now
            sampleLuma(it, turns)
        } ?: return
        latest = frame
        val detection = tracker.update(frame, mode)
        cameraStatus = cameraStatus.copy(detection = detection)
        emit()
        if (automatic && detection.captureReady) takePicture()
    }

    private fun updateRotation(display: Int) {
        rotation = display
        val displayTurns = when (display) {
            Surface.ROTATION_90 -> 1; Surface.ROTATION_180 -> 2; Surface.ROTATION_270 -> 3; else -> 0
        }
        turns = ((sensor / 90) + if (front) displayTurns else -displayTurns).mod(4)
        tracker = BoundaryTracker()
        val raw = imageSize ?: return
        val oriented = if (turns % 2 == 0) raw else Size(raw.height, raw.width)
        cameraStatus = cameraStatus.copy(frame = oriented, detection = null)
        val quarter = turns
        context.mainExecutor.execute {
            if (disposed || view.width < 1 || view.height < 1) return@execute
            val w = view.width.toFloat()
            val h = view.height.toFloat()
            val scale = minOf(w / oriented.width, h / oriented.height)
            val width = oriented.width * scale
            val height = oriented.height * scale
            val corners = Quad.Full.points
            val from = corners.flatMap { listOf(it.x * w, it.y * h) }.toFloatArray()
            val to = corners.map { it.rotate(quarter) }.flatMap {
                listOf((w - width) / 2 + it.x * width, (h - height) / 2 + it.y * height)
            }.toFloatArray()
            view.setTransform(Matrix().apply { setPolyToPoly(from, 0, to, 0, 4) })
        }
        emit()
    }

    private fun emit() {
        val snapshot = cameraStatus
        context.mainExecutor.execute { if (!disposed && resumed) state(snapshot) }
    }
    private fun captureError(message: String) { cameraStatus = cameraStatus.copy(busy = false, issue = message); emit() }
    private fun errorState(message: String) { release(); cameraStatus = cameraStatus.copy(issue = message); emit() }
    private inline fun safely(block: () -> Unit) {
        try { block() }
        catch (_: Exception) { errorState("Camera access or storage is unavailable. Retry or import images.") }
    }
    private fun release() {
        generation++
        session?.close(); session = null
        camera?.close(); camera = null
        analysis?.close(); analysis = null
        jpeg?.close(); jpeg = null
        preview?.release(); preview = null
        repeating = null
        imageSize = null
        characteristics = null
        zoom = 1f
        flash = ScanFlash.OFF
        tracker = BoundaryTracker()
        latest = null
        cameraStatus = CameraStatus()
    }
    override fun close() {
        disposed = true
        resumed = false
        view.surfaceTextureListener = null
        handler.post { release(); thread.quitSafely() }
    }
}

internal data class ScanStreams(val preview: Size, val analysis: Size, val jpeg: Size)

internal fun chooseStreams(preview: List<Size>, analysis: List<Size>, capture: List<Size>): ScanStreams? {
    fun Size.pixels() = width.toLong() * height
    fun Size.ratio() = width.toDouble() / height
    val choices = preview.filter { it.width in 320..1920 && it.height in 200..1080 }
    for (visual in choices.sortedBy { abs(it.pixels() - 640 * 480) + abs(it.ratio() - 4.0 / 3) * 100_000 }) {
        val frame = analysis.filter { it.width in 160..1280 && it.height in 120..960 && abs(it.ratio() - visual.ratio()) < .03 }
            .minByOrNull { abs(it.pixels() - 320 * 240) } ?: continue
        val photo = capture.filter { it.width >= 640 && it.height >= 480 && it.pixels() <= 12_500_000 &&
            abs(it.ratio() - visual.ratio()) < .04 }.maxByOrNull { it.pixels() } ?: continue
        return ScanStreams(visual, frame, photo)
    }
    return null
}

private fun sampleLuma(image: Image, turns: Int): LumaFrame? {
    val plane = image.planes.firstOrNull() ?: return null
    val crop = image.cropRect
    if (crop.width() < 8 || crop.height() < 8) return null
    val sideways = turns % 2 != 0
    val sourceWidth = if (sideways) crop.height() else crop.width()
    val sourceHeight = if (sideways) crop.width() else crop.height()
    val w = (sourceWidth * 160 / maxOf(sourceWidth, sourceHeight)).coerceAtLeast(8)
    val h = (sourceHeight * 160 / maxOf(sourceWidth, sourceHeight)).coerceAtLeast(8)
    val pixels = ByteArray(w * h)
    val base = plane.buffer.position()
    for (y in 0 until h) for (x in 0 until w) {
        val ox = (x + .5f) / w
        val oy = (y + .5f) / h
        val (u, v) = when (turns) {
            1 -> oy to 1f - ox
            2 -> 1f - ox to 1f - oy
            3 -> 1f - oy to ox
            else -> ox to oy
        }
        val col = crop.left + (u * crop.width()).toInt().coerceIn(0, crop.width() - 1)
        val row = crop.top + (v * crop.height()).toInt().coerceIn(0, crop.height() - 1)
        val index = base + row * plane.rowStride + col * plane.pixelStride
        if (index !in 0 until plane.buffer.limit()) return null
        pixels[y * w + x] = plane.buffer.get(index)
    }
    return LumaFrame(w, h, pixels)
}
