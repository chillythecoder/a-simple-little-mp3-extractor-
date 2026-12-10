package com.chilly.mp3extractor

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var pickButton: Button
    private lateinit var saveButton: Button
    private var selectedMp3: Uri? = null
    private var convertedWav: File? = null

    private val openAudio = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            selectedMp3 = uri
            status.text = "Selected: ${uri.lastPathSegment ?: "MP3 audio"}\nConverting to WAV…"
            setBusy(true)
            executor.execute {
                try {
                    val output = File(cacheDir, "converted-${System.currentTimeMillis()}.wav")
                    convertMp3ToWav(uri, output)
                    runOnUiThread {
                        convertedWav?.delete()
                        convertedWav = output
                        status.text = "Conversion complete. Save your WAV file."
                        progress.visibility = View.GONE
                        pickButton.isEnabled = true
                        saveButton.isEnabled = true
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        setBusy(false)
                        status.text = "Could not convert this file: ${e.message ?: "Unsupported audio"}"
                        Toast.makeText(this, "Conversion failed", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private val createWav = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("audio/wav")
    ) { uri ->
        val file = convertedWav
        if (uri != null && file != null) {
            setBusy(true)
            executor.execute {
                try {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        file.inputStream().use { input -> input.copyTo(out) }
                    } ?: throw IllegalStateException("Could not open destination")
                    runOnUiThread {
                        setBusy(false)
                        status.text = "Saved successfully!\n${uri.lastPathSegment ?: "WAV file"}"
                        Toast.makeText(this, "WAV saved", Toast.LENGTH_LONG).show()
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        setBusy(false)
                        status.text = "Save failed: ${e.message}"
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(17, 19, 24)
        window.navigationBarColor = android.graphics.Color.rgb(17, 19, 24)

        val bg = 0xFF111318.toInt()
        val white = 0xFFF4F4F5.toInt()
        val muted = 0xFFB7BAC4.toInt()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(28, 48, 28, 28)
            setBackgroundColor(bg)
        }
        val title = TextView(this).apply {
            text = "Mp3 extractor"
            textSize = 29f
            setTextColor(white)
            gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val subtitle = TextView(this).apply {
            text = "Convert MP3 audio files into WAV"
            textSize = 15f
            setTextColor(muted)
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 34)
        }
        status = TextView(this).apply {
            text = "Choose an MP3 file to get started."
            textSize = 15f
            setTextColor(white)
            gravity = Gravity.CENTER
            setPadding(8, 24, 8, 24)
        }
        progress = ProgressBar(this).apply { visibility = View.GONE }
        pickButton = Button(this).apply {
            text = "Choose MP3"
            setOnClickListener { openAudio.launch(arrayOf("audio/mpeg", "audio/mp3", "audio/*")) }
        }
        saveButton = Button(this).apply {
            text = "Save WAV"
            isEnabled = false
            setOnClickListener {
                val name = "converted-audio.wav"
                createWav.launch(name)
            }
        }
        layout.addView(title)
        layout.addView(subtitle)
        layout.addView(status, LinearLayout.LayoutParams(-1, 0, 1f))
        layout.addView(progress)
        layout.addView(pickButton, LinearLayout.LayoutParams(-1, -2))
        layout.addView(saveButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12 })
        setContentView(layout)
    }

    private fun setBusy(busy: Boolean) {
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        pickButton.isEnabled = !busy
        saveButton.isEnabled = !busy && convertedWav != null
    }

    private fun convertMp3ToWav(inputUri: Uri, outputFile: File) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var output: BufferedOutputStream? = null
        try {
            extractor.setDataSource(this, inputUri, null)
            var track = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    track = i
                    inputFormat = f
                    break
                }
            }
            if (track < 0 || inputFormat == null) throw IllegalArgumentException("No audio track found")
            extractor.selectTrack(track)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)!!
            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(inputFormat, null, null, 0)
            decoder.start()

            var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmEncoding = 2 // AudioFormat.ENCODING_PCM_16BIT
            var dataBytes = 0L
            output = BufferedOutputStream(FileOutputStream(outputFile))
            output.write(ByteArray(44)) // reserve WAV header

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var loops = 0
            while (!outputDone && loops++ < 1_000_000) {
                if (!inputDone) {
                    val inputIndex = decoder.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val buffer = decoder.getInputBuffer(inputIndex)!!
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                when (val outputIndex = decoder.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = decoder.outputFormat
                        sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> {}
                    else -> if (outputIndex >= 0) {
                        val buffer = decoder.getOutputBuffer(outputIndex)
                        if (buffer != null && info.size > 0) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val bytes = ByteArray(info.size)
                            buffer.get(bytes)
                            val pcm16 = toPcm16(bytes, pcmEncoding)
                            output.write(pcm16)
                            dataBytes += pcm16.size
                        }
                        decoder.releaseOutputBuffer(outputIndex, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                    }
                }
            }
            if (loops >= 1_000_000) throw IllegalStateException("Decoder timed out")
            output.flush()
            val raf = java.io.RandomAccessFile(outputFile, "rw")
            try {
                raf.seek(0)
                raf.write(wavHeader(dataBytes, sampleRate, channels))
            } finally { raf.close() }
        } finally {
            try { decoder?.stop() } catch (_: Exception) {}
            decoder?.release()
            extractor.release()
            output?.close()
        }
    }

    private fun toPcm16(data: ByteArray, encoding: Int): ByteArray {
        if (encoding == 2) return data
        val out = ByteArrayOutputStreamCompat(data.size)
        when (encoding) {
            3 -> { // PCM 8-bit unsigned
                for (b in data) {
                    val sample = ((b.toInt() and 0xFF) - 128) shl 8
                    out.write(sample and 0xFF)
                    out.write((sample shr 8) and 0xFF)
                }
            }
            4 -> { // PCM float
                val bb = ByteBuffer.wrap(data).order(ByteOrder.nativeOrder())
                while (bb.remaining() >= 4) {
                    val v = bb.float.coerceIn(-1f, 1f)
                    val s = (v * 32767f).toInt()
                    out.write(s and 0xFF)
                    out.write((s shr 8) and 0xFF)
                }
            }
            else -> throw IllegalArgumentException("Unsupported decoded PCM format: $encoding")
        }
        return out.toByteArray()
    }

    private fun wavHeader(dataSize: Long, sampleRate: Int, channels: Int): ByteArray {
        val byteRate = sampleRate * channels * 2
        val blockAlign = channels * 2
        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt((36 + dataSize).toInt())
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize.toInt())
        }.array()
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdown()
        convertedWav?.delete()
    }
}

// Small byte accumulator used for PCM formats other than 16-bit.
private class ByteArrayOutputStreamCompat(initialSize: Int) {
    private val stream = java.io.ByteArrayOutputStream(initialSize * 2)
    fun write(value: Int) = stream.write(value)
    fun toByteArray(): ByteArray = stream.toByteArray()
}
