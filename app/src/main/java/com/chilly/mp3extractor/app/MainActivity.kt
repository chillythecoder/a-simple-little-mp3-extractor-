
package chilly.mp3extractor.app

import android.content.ContentValues
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.io.BufferedOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MainActivity : ComponentActivity() {

    private var selectedAudioUri: Uri? = null
    private lateinit var statusText: TextView

    private val pickAudioLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                selectedAudioUri = uri
                statusText.text = "Selected: ${uri.lastPathSegment ?: "Audio file"}"
                Toast.makeText(this, "Audio selected", Toast.LENGTH_SHORT).show()
            }
        }

    private val createWavLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri: Uri? ->
            if (uri != null) {
                val source = selectedAudioUri
                if (source == null) {
                    showMessage("Select an MP3 file first")
                } else {
                    statusText.text = "Converting audio..."
                    Thread {
                        try {
                            convertToWav(source, uri)
                            runOnUiThread {
                                statusText.text = "Conversion complete!"
                                showMessage("WAV saved successfully")
                            }
                        } catch (e: Exception) {
                            runOnUiThread {
                                statusText.text = "Conversion failed"
                                showMessage("Error: ${e.message}")
                            }
                        }
                    }.start()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 60, 40, 40)
        }

        val title = TextView(this).apply {
            text = "MP3 Extractor"
            textSize = 28f
        }

        statusText = TextView(this).apply {
            text = "Choose an MP3 file to convert it to WAV."
            textSize = 16f
            setPadding(0, 30, 0, 30)
        }

        val selectButton = Button(this).apply {
            text = "Select MP3"
            setOnClickListener {
                pickAudioLauncher.launch(arrayOf("audio/mpeg", "audio/*"))
            }
        }

        val convertButton = Button(this).apply {
            text = "Convert to WAV"
            setOnClickListener {
                if (selectedAudioUri == null) {
                    showMessage("Select an MP3 file first")
                } else {
                    createWavLauncher.launch("converted_audio.wav")
                }
            }
        }

        layout.addView(title)
        layout.addView(statusText)
        layout.addView(selectButton)
        layout.addView(convertButton)

        setContentView(layout)
    }

    private fun showMessage(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun convertToWav(inputUri: Uri, outputUri: Uri) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null

        try {
            extractor.setDataSource(this, inputUri, null)

            var audioTrack = -1
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue

                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    break
                }
            }

            if (audioTrack < 0) throw IOException("No audio track found")

            extractor.selectTrack(audioTrack)
            val inputFormat = extractor.getTrackFormat(audioTrack)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IOException("Unknown audio format")

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val pcm = java.io.ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            while (!outputDone) {
                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(10000)

                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)
                            ?: throw IOException("Unable to access decoder input")

                        val sampleSize = extractor.readSampleData(inputBuffer, 0)

                        if (sampleSize < 0) {
                            codec.queueInputBuffer(
                                inputIndex, 0, 0, 0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(
                                inputIndex,
                                0,
                                sampleSize,
                                extractor.sampleTime,
                                0
                            )
                            extractor.advance()
                        }
                    }
                }

                val outputIndex = codec.dequeueOutputBuffer(info, 10000)

                when {
                    outputIndex >= 0 -> {
                        val outputBuffer = codec.getOutputBuffer(outputIndex)

                        if (outputBuffer != null && info.size > 0) {
                            outputBuffer.position(info.offset)
                            outputBuffer.limit(info.offset + info.size)

                            val bytes = ByteArray(info.size)
                            outputBuffer.get(bytes)
                            pcm.write(bytes)
                        }

                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }

                        codec.releaseOutputBuffer(outputIndex, false)
                    }

                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outputFormat = codec.outputFormat

                        sampleRate = outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                }
            }

            writeWav(outputUri, pcm.toByteArray(), sampleRate, channels)

        } finally {
            try {
                codec?.stop()
            } catch (_: Exception) {
            }

            codec?.release()
            extractor.release()
        }
    }

    private fun writeWav(
        outputUri: Uri,
        audioData: ByteArray,
        sampleRate: Int,
        channels: Int
    ) {
        val byteRate = sampleRate * channels * 2
        val totalDataLength = audioData.size + 36

        contentResolver.openOutputStream(outputUri)?.use { stream ->
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)

            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt(totalDataLength)
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(16)
            header.putShort(1)
            header.putShort(channels.toShort())
            header.putInt(sampleRate)
            header.putInt(byteRate)
            header.putShort((channels * 2).toShort())
            header.putShort(16)
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(audioData.size)

            stream.write(header.array())
            stream.write(audioData)
            stream.flush()
        } ?: throw IOException("Unable to create output file")
    }
}
