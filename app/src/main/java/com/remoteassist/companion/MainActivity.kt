
package com.remoteassist.companion

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.widget.*
import android.view.ViewGroup
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private lateinit var apiInput: EditText
    private lateinit var codeInput: EditText
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 40, 28, 30)
        }

        val heading = TextView(this).apply {
            text = "REMOTE ASSIST PRO"
            textSize = 24f
        }

        apiInput = EditText(this).apply {
            hint = "https://yourdomain.com/api/pair.php"
            textSize = 14f
        }

        codeInput = EditText(this).apply {
            hint = "Enter 8 character pairing code"
            setSingleLine(true)
        }

        val pairButton = Button(this).apply {
            text = "Connect Device"
        }

        val shareButton = Button(this).apply {
            text = "Start Screen Sharing"
        }

        status = TextView(this).apply {
            text = "Enter server URL and pairing code."
            textSize = 15f
        }

        layout.addView(heading)
        layout.addView(apiInput)
        layout.addView(codeInput)
        layout.addView(pairButton)
        layout.addView(shareButton)
        layout.addView(status)

        setContentView(layout)

        pairButton.setOnClickListener {
            val endpoint = apiInput.text.toString().trim()
            val code = codeInput.text.toString().trim()

            if (!endpoint.startsWith("https://") || code.length != 8) {
                status.text = "Enter valid HTTPS URL and 8-character code."
                return@setOnClickListener
            }

            status.text = "Connecting..."

            thread {
                try {
                    val connection =
                        URL(endpoint).openConnection() as HttpURLConnection

                    connection.requestMethod = "POST"
                    connection.connectTimeout = 15000
                    connection.readTimeout = 15000
                    connection.doOutput = true
                    connection.setRequestProperty(
                        "Content-Type",
                        "application/json"
                    )

                    val body = JSONObject()
                        .put("code", code.uppercase())
                        .put("device_name", android.os.Build.MODEL)

                    connection.outputStream.use {
                        it.write(body.toString().toByteArray())
                    }

                    val response = if (connection.responseCode in 200..299) {
                        connection.inputStream.bufferedReader().readText()
                    } else {
                        connection.errorStream?.bufferedReader()?.readText()
                            ?: "{}"
                    }

                    val result = JSONObject(response)

                    if (result.optBoolean("ok")) {
                        val token = result.getString("device_token")
                        val uploadUrl = endpoint.replace(
                            "pair.php",
                            "upload-frame.php"
                        )

                        getSharedPreferences(
                            "remoteassist",
                            MODE_PRIVATE
                        ).edit()
                            .putString("token", token)
                            .putString("api", uploadUrl)
                            .apply()

                        runOnUiThread {
                            status.text =
                                "Device paired successfully! ID: " +
                                result.optInt("device_id")
                        }
                    } else {
                        runOnUiThread {
                            status.text =
                                result.optString("message", "Pair failed")
                        }
                    }

                    connection.disconnect()

                } catch (e: Exception) {
                    runOnUiThread {
                        status.text = "Connection error: ${e.message}"
                    }
                }
            }
        }

        shareButton.setOnClickListener {
            val token = getSharedPreferences(
                "remoteassist",
                MODE_PRIVATE
            ).getString("token", null)

            if (token.isNullOrEmpty()) {
                status.text = "Please pair your device first."
                return@setOnClickListener
            }

            val manager = getSystemService(
                MEDIA_PROJECTION_SERVICE
            ) as MediaProjectionManager

            startActivityForResult(
                manager.createScreenCaptureIntent(),
                71
            )
        }
    }

    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == 71) {
            if (resultCode == RESULT_OK && data != null) {
                val serviceIntent = Intent(
                    this,
                    CaptureService::class.java
                ).apply {
                    putExtra("resultCode", resultCode)
                    putExtra("data", data)
                }

                startForegroundService(serviceIntent)

                status.text =
                    "Screen sharing started. Stop it using notification."
            } else {
                status.text = "Screen sharing permission was denied."
            }
        }
    }
}
