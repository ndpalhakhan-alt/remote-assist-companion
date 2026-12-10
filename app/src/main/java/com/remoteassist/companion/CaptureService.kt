
package com.remoteassist.companion

import android.app.*
import android.content.*
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.content.pm.ServiceInfo
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class CaptureService : Service() {

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var lastUpload = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        val channelId = "remote_assist_screen"

        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                channelId,
                "Screen Sharing",
                NotificationManager.IMPORTANCE_LOW
            )

            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }

        val notification = Notification.Builder(this, channelId)
            .setContentTitle("REMOTE ASSIST PRO")
            .setContentText("Screen sharing is active")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                101,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(101, notification)
        }

        val resultCode = intent?.getIntExtra("resultCode", 0) ?: 0

        @Suppress("DEPRECATION")
        val permissionData =
            intent?.getParcelableExtra<Intent>("data")

        if (permissionData == null || resultCode == 0) {
            stopSelf()
            return START_NOT_STICKY
        }

        val manager = getSystemService(
            MEDIA_PROJECTION_SERVICE
        ) as MediaProjectionManager

        projection = manager.getMediaProjection(
            resultCode,
            permissionData
        )

        if (projection == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        startCapture()

        return START_NOT_STICKY
    }

    private fun startCapture() {
        val metrics = resources.displayMetrics

        val width = metrics.widthPixels.coerceAtMost(720)
        val height = (
            metrics.heightPixels * width.toFloat() /
                metrics.widthPixels
            ).toInt()

        reader = ImageReader.newInstance(
            width,
            height,
            PixelFormat.RGBA_8888,
            2
        )

        val handlerThread = HandlerThread("ScreenCapture")
        handlerThread.start()

        val handler = Handler(handlerThread.looper)

        projection?.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() {
                    stopSelf()
                }
            },
            handler
        )

        display = projection?.createVirtualDisplay(
            "RemoteAssistDisplay",
            width,
            height,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader?.surface,
            null,
            handler
        )

        reader?.setOnImageAvailableListener({ source ->

            val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener

            try {
                val now = System.currentTimeMillis()

                if (now - lastUpload >= 2000) {
                    lastUpload = now

                    val plane = image.planes[0]
                    val buffer = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * width

                    val bitmap = Bitmap.createBitmap(
                        width + rowPadding / pixelStride,
                        height,
                        Bitmap.Config.ARGB_8888
                    )

                    bitmap.copyPixelsFromBuffer(buffer)

                    val cropped = Bitmap.createBitmap(
                        bitmap,
                        0,
                        0,
                        width,
                        height
                    )

                    bitmap.recycle()

                    val output = ByteArrayOutputStream()
                    cropped.compress(
                        Bitmap.CompressFormat.JPEG,
                        55,
                        output
                    )
                    cropped.recycle()

                    uploadFrame(output.toByteArray())
                }

            } catch (_: Exception) {
                // Ignore temporary frame errors.
            } finally {
                image.close()
            }

        }, handler)
    }

    private fun uploadFrame(bytes: ByteArray) {
        val prefs = getSharedPreferences(
            "remoteassist",
            MODE_PRIVATE
        )

        val token = prefs.getString("token", null) ?: return
        val api = prefs.getString("api", null) ?: return

        thread {
            try {
                val connection =
                    URL(api).openConnection() as HttpURLConnection

                connection.requestMethod = "POST"
                connection.connectTimeout = 15000
                connection.readTimeout = 15000
                connection.doOutput = true

                connection.setRequestProperty(
                    "Authorization",
                    "Bearer $token"
                )

                connection.setRequestProperty(
                    "Content-Type",
                    "image/jpeg"
                )

                connection.outputStream.use {
                    it.write(bytes)
                }

                connection.inputStream.close()
                connection.disconnect()

            } catch (_: Exception) {
                // Network errors can be retried on next frame.
            }
        }
    }

    override fun onDestroy() {
        display?.release()
        reader?.close()
        projection?.stop()
        super.onDestroy()
    }
}
