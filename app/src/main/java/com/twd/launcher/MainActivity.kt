package com.twd.launcher

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var exeText: TextView
    private lateinit var btnPlay: Button
    private lateinit var btnExtract: Button

    private val gameDir = File(
        Environment.getExternalStorageDirectory(),
        "Download/The.Walking.Dead.Streets.of.Survival"
    )
    private val runtimeDir: File by lazy { File(filesDir, "runtime") }
    private var targetExe: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        exeText = findViewById(R.id.exeText)
        btnPlay = findViewById(R.id.btnPlay)
        btnExtract = findViewById(R.id.btnExtract)

        checkStoragePermission()
        scanGameFolder()

        btnExtract.setOnClickListener { extractEmbeddedRuntime() }
        btnPlay.setOnClickListener { launchGame() }
    }

    override fun onResume() {
        super.onResume()
        scanGameFolder()
    }

    private fun checkStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        }
    }

    private fun scanGameFolder() {
        if (!gameDir.exists()) {
            exeText.text = "Klasör bulunamadı: ${gameDir.absolutePath}"
            return
        }
        val exes = gameDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("exe", ignoreCase = true) }
            .filterNot { it.name.contains("unins", true) || it.name.contains("crash", true) }
            .toList()

        targetExe = exes.maxByOrNull { it.length() }
        exeText.text = if (targetExe != null) {
            "Algılanan EXE: ${targetExe!!.name}"
        } else {
            "Klasörde .exe bulunamadı (${gameDir.name})"
        }
    }

    private fun extractEmbeddedRuntime() {
        statusText.text = "Gömülü runtime çıkartılıyor..."
        btnExtract.isEnabled = false
        thread {
            try {
                runtimeDir.mkdirs()
                val zipStream = ZipInputStream(assets.open("runtime/runtime.zip"))
                var entry = zipStream.nextEntry
                while (entry != null) {
                    val outFile = File(runtimeDir, entry.name)
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { out -> zipStream.copyTo(out) }
                        if (entry.name.startsWith("bin/")) {
                            outFile.setExecutable(true, false)
                        }
                    }
                    zipStream.closeEntry()
                    entry = zipStream.nextEntry
                }
                zipStream.close()
                runOnUiThread {
                    statusText.text = "Runtime hazır: ${runtimeDir.absolutePath}"
                    btnExtract.isEnabled = true
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "Runtime paketi bulunamadı (assets/runtime/runtime.zip eklenmeli)"
                    btnExtract.isEnabled = true
                }
            }
        }
    }

    private fun launchGame() {
        val exe = targetExe
        if (exe == null) {
            statusText.text = "Önce klasörde .exe dosyası olmalı."
            return
        }
        val box64 = File(runtimeDir, "bin/box64")
        val wine = File(runtimeDir, "bin/wine64")
        if (!box64.exists() || !wine.exists()) {
            statusText.text = "Önce gömülü runtime kurulu olmalı (RUNTIME KUR)."
            return
        }

        statusText.text = "Başlatılıyor: ${exe.name}..."
        thread {
            try {
                val pb = ProcessBuilder(box64.absolutePath, wine.absolutePath, exe.absolutePath)
                pb.directory(exe.parentFile)
                val env = pb.environment()
                env["WINEPREFIX"] = File(runtimeDir, "prefix").absolutePath
                env["WINEDLLOVERRIDES"] = "d3d11=n,b;dxgi=n,b"
                env["VK_ICD_FILENAMES"] = File(runtimeDir, "icd/vortek_icd.json").absolutePath
                env["BOX64_DYNAREC"] = "1"
                env["HOME"] = runtimeDir.absolutePath
                pb.redirectErrorStream(true)
                val process = pb.start()
                val exitCode = process.waitFor()
                runOnUiThread {
                    statusText.text = "Oyun kapandı (çıkış kodu: $exitCode)"
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "Başlatma hatası: ${e.message}"
                }
            }
        }
    }
}
