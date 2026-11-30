package com.winisobooter.app

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.RandomAccessFile

class QemuRunner(private val context: Context) {

    data class BootConfig(
        val isoUri: Uri?,
        val ramMb: Int,
        val cpuCores: Int,
        val diskSizeGb: Int = 20
    )

    private val workDir: File
        get() = File(context.filesDir, "vm_arm64").apply { mkdirs() }

    val diskFile: File
        get() = File(workDir, "win11_arm64.img")

    val serialLogFile: File
        get() = File(workDir, "serial.log")

    private val firmwareFile: File
        get() = File(workDir, "QEMU_EFI.fd")

    fun ensureFirmwareCopied(onLog: (String) -> Unit): File? {
        if (firmwareFile.exists() && firmwareFile.length() > 0L) {
            return firmwareFile
        }
        return try {
            context.assets.open("firmware/QEMU_EFI.fd").use { input ->
                FileOutputStream(firmwareFile).use { output ->
                    input.copyTo(output)
                }
            }
            onLog("Firmware UEFI disalin ke: ${firmwareFile.absolutePath}")
            firmwareFile
        } catch (e: Exception) {
            onLog("Peringatan: gagal menyalin assets/firmware/QEMU_EFI.fd (${e.message})")
            null
        }
    }

    fun createRawDiskIfMissing(sizeGb: Int, onLog: (String) -> Unit): File {
        val target = diskFile
        if (target.exists() && target.length() > 0L) {
            onLog("Virtual disk sudah ada: ${target.name} (${target.length() / (1024 * 1024)} MB)")
            return target
        }

        val totalBytes = sizeGb.toLong() * 1024L * 1024L * 1024L
        onLog("Membuat virtual disk RAW ${sizeGb} GB (sparse allocation)...")
        RandomAccessFile(target, "rw").use { raf ->
            raf.setLength(totalBytes)
        }
        onLog("Virtual disk siap di: ${target.absolutePath}")
        return target
    }

    fun resolveQemuBinary(onLog: (String) -> Unit): String? {
        val nativeLibDir = File(context.applicationInfo.nativeLibraryDir)
        val candidateSo = File(nativeLibDir, "libqemu_system_aarch64.so")
        if (candidateSo.exists()) {
            onLog("Ditemukan binary QEMU di nativeLibraryDir: ${candidateSo.absolutePath}")
            return candidateSo.absolutePath
        }

        val fallbackBin = File(workDir, "qemu-system-aarch64")
        if (fallbackBin.exists()) {
            fallbackBin.setExecutable(true, false)
            return fallbackBin.absolutePath
        }

        onLog("Binary QEMU belum ditemukan di ${candidateSo.absolutePath} maupun ${fallbackBin.absolutePath}.")
        return null
    }

    fun buildQemuCommand(
        qemuBinary: String,
        firmwarePath: String?,
        diskPath: String,
        isoFdPath: String?,
        serialLogPath: String,
        config: BootConfig
    ): List<String> {
        val cmd = mutableListOf(
            qemuBinary,
            "-M", "virt",
            "-cpu", "cortex-a72",
            "-smp", config.cpuCores.coerceIn(1, 8).toString(),
            "-m", config.ramMb.coerceAtLeast(512).toString(),
            "-device", "ramfb",
            "-device", "qemu-xhci",
            "-device", "usb-kbd",
            "-device", "usb-tablet",
            "-drive", "file=$diskPath,if=virtio,format=raw",
            "-netdev", "user,id=net0",
            "-device", "virtio-net-pci,netdev=net0",
            "-nographic",
            "-serial", "file:$serialLogPath"
        )

        if (firmwarePath != null) {
            cmd.addAll(listOf("-bios", firmwarePath))
        }

        if (isoFdPath != null) {
            cmd.addAll(
                listOf(
                    "-drive", "file=$isoFdPath,if=none,id=cdrom0,format=raw,readonly=on",
                    "-device", "virtio-blk-pci,drive=cdrom0"
                )
            )
        }

        return cmd
    }

    fun runBootProcess(
        config: BootConfig,
        onLog: (String) -> Unit,
        onFinished: (Int) -> Unit
    ): Process? {
        val qemuBin = resolveQemuBinary(onLog)
        val fw = ensureFirmwareCopied(onLog)
        val disk = createRawDiskIfMissing(config.diskSizeGb, onLog)

        val serialFile = serialLogFile
        if (serialFile.exists()) {
            serialFile.delete()
        }
        onLog("Log serial akan ditulis ke: ${serialFile.absolutePath}")

        var pfd: ParcelFileDescriptor? = null
        val isoFdPath: String? = if (config.isoUri != null) {
            try {
                pfd = context.contentResolver.openFileDescriptor(config.isoUri, "r")
                val fdNum = pfd?.fd
                if (fdNum != null) {
                    val path = "/proc/self/fd/$fdNum"
                    onLog("ISO terhubung via FD: $path")
                    path
                } else {
                    onLog("Gagal membuka file descriptor ISO.")
                    pfd?.close()
                    pfd = null
                    null
                }
            } catch (e: Exception) {
                onLog("Error membuka ISO URI: ${e.message}")
                pfd?.close()
                pfd = null
                null
            }
        } else {
            onLog("Menjalankan tanpa ISO (boot langsung dari disk jika sudah terinstal).")
            null
        }

        val command = buildQemuCommand(
            qemuBinary = qemuBin ?: "qemu-system-aarch64",
            firmwarePath = fw?.absolutePath,
            diskPath = disk.absolutePath,
            isoFdPath = isoFdPath,
            serialLogPath = serialFile.absolutePath,
            config = config
        )

        onLog("Perintah:\n${command.joinToString(" ")}\n")

        if (qemuBin == null) {
            try {
                pfd?.close()
            } catch (_: Exception) {
            }
            onLog("Simulasi mode kering selesai: lengkapi binary libqemu_system_aarch64.so agar proses benar-benar dieksekusi.")
            onFinished(-1)
            return null
        }

        return try {
            val nativeLibPath = context.applicationInfo.nativeLibraryDir
            val builder = ProcessBuilder(command)
                .directory(workDir)
                .redirectErrorStream(true)

            val currentLdPath = builder.environment()["LD_LIBRARY_PATH"]
            builder.environment()["LD_LIBRARY_PATH"] = if (currentLdPath.isNullOrBlank()) {
                nativeLibPath
            } else {
                "$nativeLibPath:$currentLdPath"
            }

            val process = builder.start()

            Thread {
                try {
                    BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            onLog(line ?: "")
                        }
                    }
                    val exitCode = process.waitFor()
                    if (serialFile.exists() && serialFile.length() > 0L) {
                        onLog("\n--- Cuplikan serial.log (${serialFile.length()} bytes) ---")
                        val tailLines = serialFile.readLines().takeLast(30)
                        tailLines.forEach { onLog(it) }
                    } else {
                        onLog("\nserial.log kosong atau belum terisi.")
                    }
                    onFinished(exitCode)
                } catch (e: Exception) {
                    onLog("Stream proses terhenti: ${e.message}")
                    onFinished(-1)
                } finally {
                    try {
                        pfd?.close()
                    } catch (_: Exception) {
                    }
                }
            }.start()

            process
        } catch (e: Exception) {
            try {
                pfd?.close()
            } catch (_: Exception) {
            }
            onLog("Gagal menjalankan ProcessBuilder: ${e.message}")
            onFinished(-1)
            null
        }
    }
}
