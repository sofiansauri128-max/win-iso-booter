package com.winisobooter.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.winisobooter.app.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var qemuRunner: QemuRunner
    private var selectedIsoUri: Uri? = null
    private var activeProcess: Process? = null

    private val isoPickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: SecurityException) {
                }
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

        qemuRunner = QemuRunner(this)

        binding.btnPickIso.setOnClickListener {
            isoPickerLauncher.launch(arrayOf("application/x-iso9660-image", "application/octet-stream", "*/*"))
        }

        binding.btnCreateDisk.setOnClickListener {
            val diskGb = binding.etDiskGb.text.toString().toIntOrNull() ?: 20
            Thread {
                qemuRunner.createRawDiskIfMissing(diskGb) { msg -> appendLog(msg) }
                qemuRunner.ensureFirmwareCopied { msg -> appendLog(msg) }
            }.start()
        }

        binding.btnPrepareBoot.setOnClickListener {
            if (activeProcess != null) {
                appendLog("Proses QEMU masih berjalan.")
                return@setOnClickListener
            }

            val ramMb = binding.etRamMb.text.toString().toIntOrNull() ?: 2048
            val cpuCores = binding.etCpuCores.text.toString().toIntOrNull() ?: 2
            val diskGb = binding.etDiskGb.text.toString().toIntOrNull() ?: 20

            val config = QemuRunner.BootConfig(
                isoUri = selectedIsoUri,
                ramMb = ramMb,
                cpuCores = cpuCores,
                diskSizeGb = diskGb
            )

            binding.tvLog.text = ""
            setRunningState(true)

            activeProcess = qemuRunner.runBootProcess(
                config = config,
                onLog = { line -> appendLog(line) },
                onFinished = { code ->
                    runOnUiThread {
                        activeProcess = null
                        setRunningState(false)
                        appendLog("\nProses selesai dengan exit code: $code")
                    }
                }
            )
        }

        binding.btnStopBoot.setOnClickListener {
            activeProcess?.destroyForcibly()
            activeProcess = null
            setRunningState(false)
            appendLog("Proses QEMU dihentikan pengguna.")
        }
    }

    private fun setRunningState(running: Boolean) {
        binding.btnPrepareBoot.isEnabled = !running
        binding.btnStopBoot.isEnabled = running
    }

    private fun appendLog(message: String) {
        runOnUiThread {
            val current = binding.tvLog.text.toString()
            binding.tvLog.text = if (current.isBlank()) message else "$current\n$message"
        }
    }

    override fun onDestroy() {
        activeProcess?.destroyForcibly()
        super.onDestroy()
    }
}
