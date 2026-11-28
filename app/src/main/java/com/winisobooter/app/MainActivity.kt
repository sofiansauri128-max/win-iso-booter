package com.winisobooter.app

import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.winisobooter.app.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var selectedIsoUri: Uri? = null

    private val isoPickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                selectedIsoUri = uri
                binding.tvSelectedIso.text = "ISO: ${uri.lastPathSegment ?: uri}"
                appendLog("File ISO dipilih: $uri")
            } else {
                appendLog("Pemilihan ISO dibatalkan.")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnPickIso.setOnClickListener {
            isoPickerLauncher.launch(arrayOf("application/x-iso9660-image", "application/octet-stream", "*/*"))
        }

        binding.btnPrepareBoot.setOnClickListener {
            val ramMb = binding.etRamMb.text.toString().toIntOrNull() ?: 2048
            val cpuCores = binding.etCpuCores.text.toString().toIntOrNull() ?: 2
            val isoRef = selectedIsoUri?.toString() ?: "<belum_dipilih.iso>"

            val qemuPreview = """
                Target VM siap dikonfigurasi:
                - RAM: ${ramMb} MB
                - CPU Cores: $cpuCores
                - CD-ROM ISO: $isoRef
                - Catatan: Tahap berikutnya akan menghubungkan binary QEMU + firmware UEFI.
            """.trimIndent()

            binding.tvLog.text = qemuPreview
        }
    }

    private fun appendLog(message: String) {
        val current = binding.tvLog.text.toString()
        binding.tvLog.text = if (current.isBlank()) message else "$current\n$message"
    }
}
