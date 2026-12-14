package com.geostamp.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.location.Location
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.Switch
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Camera
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import com.geostamp.camera.databinding.ActivityMainBinding
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var fusedLocationClient: FusedLocationProviderClient

    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var aiCinematicEnabled = false
    private var lastFaceRect: android.graphics.Rect? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var lensFacing = CameraSelector.LENS_FACING_BACK
    private var flashEnabled = false

    private var selectedGalleryBitmap: Bitmap? = null

    private var liveLat: Double? = null
    private var liveLon: Double? = null
    private var liveAccuracy: Float? = null

    private var useCustomCoords = false
    private var customLat = "-4.89876"
    private var customLon = "104.90987"

    private var useCustomDate = false
    private var customDateStr = ""

    private var remarkText = ""

    private val clockHandler = Handler(Looper.getMainLooper())
    private val dateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale("id", "ID"))

    private val clockRunnable = object : Runnable {
        override fun run() {
            updateHudOverlay()
            clockHandler.postDelayed(this, 1000)
        }
    }

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val loc: Location = result.lastLocation ?: return
            liveLat = loc.latitude
            liveLon = loc.longitude
            liveAccuracy = loc.accuracy
            updateHudOverlay()
        }
    }

    private val galleryLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            contentResolver.openInputStream(uri)?.use { stream ->
                val bmp = BitmapFactory.decodeStream(stream)
                if (bmp != null) {
                    selectedGalleryBitmap = bmp
                    binding.ivGalleryPreview.setImageBitmap(bmp)
                    binding.ivGalleryPreview.visibility = View.VISIBLE
                    binding.viewFinder.visibility = View.GONE
                    binding.btnCapture.visibility = View.GONE
                    binding.btnRecordVideo.visibility = View.GONE
                    binding.btnSwitchCamera.visibility = View.GONE
                    binding.btnSaveGalleryPhoto.visibility = View.VISIBLE
                    binding.btnCancelGallery.visibility = View.VISIBLE
                }
            }
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val camGranted = perms[Manifest.permission.CAMERA] == true
        val locGranted = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (camGranted) startCamera()
        else Toast.makeText(this, "Izin kamera diperlukan", Toast.LENGTH_LONG).show()

        if (locGranted) startLocationUpdates()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        cameraExecutor = Executors.newSingleThreadExecutor()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        customDateStr = dateFormat.format(Date())

        checkPermissionsAndStart()

        binding.btnCapture.setOnClickListener { takePhoto() }
        binding.btnRecordVideo.setOnClickListener { toggleVideoRecording() }
        binding.btnPickGallery.setOnClickListener { galleryLauncher.launch("image/*") }
        binding.btnSaveGalleryPhoto.setOnClickListener { saveSelectedGalleryPhoto() }
        binding.btnCancelGallery.setOnClickListener { exitGalleryMode() }

        binding.btnSwitchCamera.setOnClickListener {
            if (activeRecording != null) {
                Toast.makeText(this, "Hentikan rekaman sebelum mengganti kamera", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK)
                CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
            Toast.makeText(
                this,
                if (lensFacing == CameraSelector.LENS_FACING_FRONT) "Kamera Depan" else "Kamera Belakang",
                Toast.LENGTH_SHORT
            ).show()
            startCamera()
        }
        binding.btnFlash.setOnClickListener {
            flashEnabled = !flashEnabled
            imageCapture?.flashMode = if (flashEnabled)
                ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
            Toast.makeText(
                this,
                if (flashEnabled) "Flash: ON" else "Flash: OFF",
                Toast.LENGTH_SHORT
            ).show()
        }
        binding.btnSettings.setOnClickListener { showStampSettingsDialog() }
        binding.btnQuickEdit.setOnClickListener { showStampSettingsDialog() }
        binding.btnOpenMaps.setOnClickListener { openInGoogleMaps() }
        binding.tvGpsStatus.setOnClickListener {
            if (hasLocationPermission()) {
                startLocationUpdates()
                Toast.makeText(this, "Menyegarkan sinyal GPS...", Toast.LENGTH_SHORT).show()
            }
        }
        binding.stampOverlay.setOnClickListener { openInGoogleMaps() }
    }

    private fun exitGalleryMode() {
        selectedGalleryBitmap = null
        binding.ivGalleryPreview.visibility = View.GONE
        binding.viewFinder.visibility = View.VISIBLE
        binding.btnCapture.visibility = View.VISIBLE
        binding.btnRecordVideo.visibility = View.VISIBLE
        binding.btnSwitchCamera.visibility = View.VISIBLE
        binding.btnSaveGalleryPhoto.visibility = View.GONE
        binding.btnCancelGallery.visibility = View.GONE
    }

    private fun saveSelectedGalleryPhoto() {
        val src = selectedGalleryBitmap ?: return
        val coordSnap = getActiveCoordString()
        val dateSnap = getActiveDateString()
        val remarkSnap = remarkText
        cameraExecutor.execute {
            val stamped = drawStampOnBitmap(src, coordSnap, dateSnap, remarkSnap)
            saveBitmapToGallery(stamped)
            runOnUiThread {
                Toast.makeText(
                    this,
                    "Foto galeri dengan stamp tersimpan di Pictures/GeoStampCamera",
                    Toast.LENGTH_SHORT
                ).show()
                exitGalleryMode()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun toggleVideoRecording() {
        val vc = videoCapture ?: return
        val curRecording = activeRecording
        if (curRecording != null) {
            curRecording.stop()
            activeRecording = null
            return
        }

        val name = "GeoStamp_VID_${System.currentTimeMillis()}.mp4"
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/GeoStampCamera")
            }
        }

        val mediaStoreOutput = MediaStoreOutputOptions.Builder(
            contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(contentValues).build()

        var pending = vc.output.prepareRecording(this, mediaStoreOutput)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            pending = pending.withAudioEnabled()
        }

        activeRecording = pending.start(ContextCompat.getMainExecutor(this)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> {
                    binding.btnRecordVideo.text = "Stop"
                }
                is VideoRecordEvent.Finalize -> {
                    binding.btnRecordVideo.text = "Rekam"
                    activeRecording = null
                    if (!event.hasError()) {
                        Toast.makeText(
                            this,
                            "Video tersimpan di Movies/GeoStampCamera",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        clockHandler.post(clockRunnable)
        if (hasLocationPermission()) startLocationUpdates()
    }

    override fun onPause() {
        super.onPause()
        clockHandler.removeCallbacks(clockRunnable)
        fusedLocationClient.removeLocationUpdates(locationCallback)
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
    }

    private fun openInGoogleMaps() {
        val lat = if (useCustomCoords) customLat.toDoubleOrNull() else liveLat
        val lon = if (useCustomCoords) customLon.toDoubleOrNull() else liveLon
        if (lat == null || lon == null) {
            Toast.makeText(this, "Koordinat belum tersedia", Toast.LENGTH_SHORT).show()
            return
        }
        val label = Uri.encode(remarkText.ifBlank { "Lokasi GeoStamp" })
        val gmmIntentUri = Uri.parse("geo:$lat,$lon?q=$lat,$lon($label)")
        val mapIntent = Intent(Intent.ACTION_VIEW, gmmIntentUri).apply {
            setPackage("com.google.android.apps.maps")
        }
        if (mapIntent.resolveActivity(packageManager) != null) {
            startActivity(mapIntent)
        } else {
            val webUri = Uri.parse("https://www.google.com/maps?q=$lat,$lon")
            startActivity(Intent(Intent.ACTION_VIEW, webUri))
        }
    }

    private fun checkPermissionsAndStart() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.CAMERA)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (!hasLocationPermission()) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        if (needed.isEmpty()) {
            startCamera()
            startLocationUpdates()
        } else {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        if (!hasLocationPermission()) return
        // Tahap 1: Ambil lokasi terakhir yang tersimpan agar langsung tampil instan
        fusedLocationClient.lastLocation.addOnSuccessListener { loc ->
            if (loc != null && liveLat == null) {
                liveLat = loc.latitude
                liveLon = loc.longitude
                liveAccuracy = loc.accuracy
                updateHudOverlay()
            }
        }
        // Tahap 2: Paksa penguncian GPS segar secepatnya
        val cts = CancellationTokenSource()
        fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
            .addOnSuccessListener { loc ->
                if (loc != null) {
                    liveLat = loc.latitude
                    liveLon = loc.longitude
                    liveAccuracy = loc.accuracy
                    updateHudOverlay()
                }
            }
        // Tahap 3: Stream update real-time tanpa menahan fix awal (waitForAccurateLocation = false)
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
            .setMinUpdateIntervalMillis(500L)
            .setWaitForAccurateLocation(false)
            .build()
        fusedLocationClient.requestLocationUpdates(req, locationCallback, Looper.getMainLooper())
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(binding.viewFinder.surfaceProvider)
            }
            imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setFlashMode(if (flashEnabled) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF)
                .build()

            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(Quality.HD))
                .build()
            videoCapture = VideoCapture.withOutput(recorder)

            val faceDetector = FaceDetection.getClient(
                FaceDetectorOptions.Builder()
                    .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                    .build()
            )
            val imageAnalyzer = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also { analysis ->
                    analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                        val mediaImage = imageProxy.image
                        if (mediaImage != null) {
                            // 1. Auto Lighting Balance via luminance
                            val yBuf = imageProxy.planes[0].buffer
                            var sum = 0L
                            val step = 16
                            var count = 0
                            while (yBuf.remaining() > step) {
                                sum += (yBuf.get().toInt() and 0xFF)
                                count++
                                yBuf.position(yBuf.position() + step - 1)
                            }
                            val avgLuma = if (count > 0) sum / count else 128L
                            camera?.cameraControl?.let { ctrl ->
                                val range = camera?.cameraInfo?.exposureState?.exposureCompensationRange
                                if (range != null) {
                                    val idx = when {
                                        avgLuma < 75 -> (range.upper / 2).coerceAtLeast(1)
                                        avgLuma > 185 -> (range.lower / 2).coerceAtMost(-1)
                                        else -> 0
                                    }
                                    ctrl.setExposureCompensationIndex(idx)
                                }
                            }
                            // 2. ML Kit Face Detection
                            val img = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                            faceDetector.process(img)
                                .addOnSuccessListener { faces ->
                                    lastFaceRect = faces.firstOrNull()?.boundingBox
                                }
                                .addOnCompleteListener { imageProxy.close() }
                        } else {
                            imageProxy.close()
                        }
                    }
                }

            val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
            try {
                cameraProvider.unbindAll()
                camera = cameraProvider.bindToLifecycle(this, selector, preview, imageCapture, videoCapture, imageAnalyzer)
            } catch (e: Exception) {
                Toast.makeText(this, "Gagal membuka kamera: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun getActiveCoordString(): String {
        return if (useCustomCoords) {
            val latVal = customLat.toDoubleOrNull()
            val lonVal = customLon.toDoubleOrNull()
            if (latVal != null && lonVal != null) {
                String.format(Locale.US, "%.5f, %.5f", latVal, lonVal)
            } else {
                "$customLat, $customLon"
            }
        } else {
            val lat = liveLat
            val lon = liveLon
            if (lat != null && lon != null) {
                String.format(Locale.US, "%.5f, %.5f", lat, lon)
            } else {
                "Mencari koordinat..."
            }
        }
    }

    private fun getActiveDateString(): String {
        return if (useCustomDate && customDateStr.isNotBlank()) {
            customDateStr
        } else {
            dateFormat.format(Date())
        }
    }

    private fun updateHudOverlay() {
        val coordText = getActiveCoordString()
        val dateText = getActiveDateString()

        binding.tvStampCoords.text = coordText
        binding.tvStampDate.text = dateText

        if (remarkText.isNotBlank()) {
            binding.tvStampRemark.visibility = View.VISIBLE
            binding.tvStampRemark.text = remarkText
        } else {
            binding.tvStampRemark.visibility = View.GONE
        }

        binding.tvGpsStatus.text = when {
            useCustomCoords -> "KOORDINAT: CUSTOM"
            liveLat != null -> "GPS: LIVE (±${liveAccuracy?.toInt() ?: 0}m)"
            else -> "GPS: Mencari sinyal..."
        }
    }

    private fun showStampSettingsDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_stamp_settings, null)
        val swCoords = dialogView.findViewById<Switch>(R.id.swCustomCoords)
        val etGmapsLink = dialogView.findViewById<EditText>(R.id.etGmapsLink)
        val etLat = dialogView.findViewById<EditText>(R.id.etCustomLat)
        val etLon = dialogView.findViewById<EditText>(R.id.etCustomLon)
        val swDate = dialogView.findViewById<Switch>(R.id.swCustomDate)
        val etDate = dialogView.findViewById<EditText>(R.id.etCustomDate)
        val etRemark = dialogView.findViewById<EditText>(R.id.etRemark)

        swCoords.isChecked = useCustomCoords
        etLat.setText(if (useCustomCoords) customLat else liveLat?.let { String.format(Locale.US, "%.5f", it) } ?: customLat)
        etLon.setText(if (useCustomCoords) customLon else liveLon?.let { String.format(Locale.US, "%.5f", it) } ?: customLon)

        swDate.isChecked = useCustomDate
        etDate.setText(if (useCustomDate) customDateStr else dateFormat.format(Date()))
        etRemark.setText(remarkText)

        AlertDialog.Builder(this)
            .setTitle("Pengaturan GeoStamp")
            .setView(dialogView)
            .setPositiveButton("Simpan") { _, _ ->
                val gmapsRaw = etGmapsLink.text.toString().trim()
                val match = Regex("(-?\\d{1,3}\\.\\d+)\\s*,\\s*(-?\\d{1,3}\\.\\d+)").find(gmapsRaw)
                if (match != null) {
                    useCustomCoords = true
                    customLat = match.groupValues[1]
                    customLon = match.groupValues[2]
                } else {
                    useCustomCoords = swCoords.isChecked
                    customLat = etLat.text.toString().trim().ifEmpty { "-4.89876" }
                    customLon = etLon.text.toString().trim().ifEmpty { "104.90987" }
                }
                useCustomDate = swDate.isChecked
                customDateStr = etDate.text.toString().trim()
                remarkText = etRemark.text.toString().trim()
                updateHudOverlay()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun takePhoto() {
        val capture = imageCapture ?: return
        val coordSnap = getActiveCoordString()
        val dateSnap = getActiveDateString()
        val remarkSnap = remarkText

        capture.takePicture(
            cameraExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    try {
                        val bitmap = imageProxyToBitmap(image)
                        val stamped = drawStampOnBitmap(bitmap, coordSnap, dateSnap, remarkSnap)
                        saveBitmapToGallery(stamped)
                        runOnUiThread {
                            Toast.makeText(
                                this@MainActivity,
                                "Foto tersimpan di Galeri (Pictures/GeoStampCamera)",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    } finally {
                        image.close()
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    runOnUiThread {
                        Toast.makeText(
                            this@MainActivity,
                            "Gagal mengambil foto: ${exception.message}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        )
    }

    private fun imageProxyToBitmap(image: ImageProxy): Bitmap {
        val buffer = image.planes[0].buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val matrix = Matrix().apply { postRotate(image.imageInfo.rotationDegrees.toFloat()) }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
    }

    private fun drawStampOnBitmap(
        src: Bitmap,
        coords: String,
        dateStr: String,
        remark: String
    ): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)

        val baseSize = (out.width * 0.030f).coerceAtLeast(28f)
        val paintCoord = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = baseSize
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val paintDate = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E5E7EB")
            textSize = baseSize * 0.88f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        val paintRemark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FDE047")
            textSize = baseSize * 0.90f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val bgPaint = Paint().apply {
            color = Color.argb(155, 0, 0, 0)
        }

        val lines = mutableListOf(
            Pair(coords, paintCoord),
            Pair(dateStr, paintDate)
        )
        if (remark.isNotBlank()) {
            remark.split("\n").forEach { line ->
                if (line.isNotBlank()) lines.add(Pair(line, paintRemark))
            }
        }

        val padX = baseSize * 0.6f
        val padY = baseSize * 0.5f
        val lineGap = baseSize * 0.35f
        val maxW = lines.maxOf { it.second.measureText(it.first) }
        val totalH = lines.sumOf { (it.second.textSize + lineGap).toDouble() }.toFloat()

        val margin = out.width * 0.03f
        val boxLeft = margin
        val boxBottom = out.height - margin
        val boxTop = boxBottom - totalH - padY * 2
        val boxRight = boxLeft + maxW + padX * 2

        canvas.drawRoundRect(
            RectF(boxLeft, boxTop, boxRight, boxBottom),
            baseSize * 0.4f,
            baseSize * 0.4f,
            bgPaint
        )

        var y = boxTop + padY + baseSize
        for ((text, paint) in lines) {
            canvas.drawText(text, boxLeft + padX, y, paint)
            y += paint.textSize + lineGap
        }

        return out
    }

    private fun saveBitmapToGallery(bitmap: Bitmap) {
        val filename = "GeoStamp_${System.currentTimeMillis()}.jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/GeoStampCamera")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return
        contentResolver.openOutputStream(uri)?.use { stream ->
            val baos = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, baos)
            stream.write(baos.toByteArray())
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
        }

        val lat = if (useCustomCoords) customLat.toDoubleOrNull() else liveLat
        val lon = if (useCustomCoords) customLon.toDoubleOrNull() else liveLon
        if (lat != null && lon != null) {
            contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                val exif = ExifInterface(pfd.fileDescriptor)
                exif.setLatLong(lat, lon)
                exif.saveAttributes()
            }
        }
    }
}
