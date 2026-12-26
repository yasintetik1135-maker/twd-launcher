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
    private lateinit var pathText: TextView
    private lateinit var runtimeStatusText: TextView
    private lateinit var btnPlay: Button
    private lateinit var btnExtract: Button
    private lateinit var btnRescan: Button

    private val candidateDirs: List<File> by lazy {
        val root = Environment.getExternalStorageDirectory()
        listOf(
            File(root, "Download/New Folder/The.Walking.Dead.Streets.of.Survival"),
            File(root, "Download/The.Walking.Dead.Streets.of.Survival")
        )
    }

    private val runtimeDir: File by lazy { File(filesDir, "runtime") }
    private var gameDir: File? = null
    private var targetExe: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        exeText = findViewById(R.id.exeText)
        pathText = findViewById(R.id.pathText)
        runtimeStatusText = findViewById(R.id.runtimeStatusText)
        btnPlay = findViewById(R.id.btnPlay)
        btnExtract = findViewById(R.id.btnExtract)
        btnRescan = findViewById(R.id.btnRescan)

        checkStoragePermission()
        scanGameFolder()
        updateRuntimeStatus()

        btnExtract.setOnClickListener { extractEmbeddedRuntime() }
        btnPlay.setOnClickListener { launchGame() }
        btnRescan.setOnClickListener {
            scanGameFolder()
            updateRuntimeStatus()
        }
    }

    override fun onResume() {
        super.onResume()
        scanGameFolder()
        updateRuntimeStatus()
    }

    private fun checkStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        }
    }

    private fun findGameFolder(): File? {
        candidateDirs.firstOrNull { it.exists() && it.isDirectory }?.let { return it }
        val downloadRoot = File(Environment.getExternalStorageDirectory(), "Download")
        if (!downloadRoot.exists()) return null
        return downloadRoot.walkTopDown()
            .maxDepth(3)
            .firstOrNull { it.isDirectory && it.name.equals("The.Walking.Dead.Streets.of.Survival", ignoreCase = true) }
    }

    private fun scanGameFolder() {
        val dir = findGameFolder()
        gameDir = dir
        if (dir == null) {
            exeText.text = "Klasör bulunamadı"
            pathText.text = "Aranan: Download/New Folder/The.Walking.Dead.Streets.of.Survival"
            targetExe = null
            statusText.text = "Durum: Tüm dosya erişim iznini ve klasör konumunu kontrol et."
            return
        }

        pathText.text = dir.absolutePath
        val exes = dir.walkTopDown()
            .filter { it.isFile && it.extension.equals("exe", ignoreCase = true) }
            .filterNot { it.name.contains("unins", true) || it.name.contains("crash", true) }
            .toList()

        targetExe = exes.maxByOrNull { it.length() }
        if (targetExe != null) {
            exeText.text = targetExe!!.name
            statusText.text = "Durum: Oyun dosyası algılandı (${exes.size} exe bulundu)."
        } else {
            exeText.text = "Klasörde .exe yok"
            statusText.text = "Durum: Klasör bulundu ama içinde .exe dosyası yok."
        }
    }

    private fun updateRuntimeStatus() {
        val box64 = File(runtimeDir, "bin/box64")
        val wine = File(runtimeDir, "bin/wine64")
        runtimeStatusText.text = if (box64.exists() && wine.exists()) {
            "Runtime: Kurulu (Box64 + Wine64)"
        } else {
            "Runtime: Eksik (runtime.zip gerekli)"
        }
    }

    private fun extractEmbeddedRuntime() {
        statusText.text = "Durum: Gömülü runtime çıkartılıyor..."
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
                    statusText.text = "Durum: Runtime kurulumu tamamlandı."
                    updateRuntimeStatus()
                    btnExtract.isEnabled = true
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "Durum: APK içinde runtime.zip bulunamadı."
                    btnExtract.isEnabled = true
                }
            }
        }
    }

    private fun launchGame() {
        val exe = targetExe
        if (exe == null) {
            statusText.text = "Durum: Başlatılacak .exe bulunamadı."
            return
        }
        val box64 = File(runtimeDir, "bin/box64")
        val wine = File(runtimeDir, "bin/wine64")
        if (!box64.exists() || !wine.exists()) {
            statusText.text = "Durum: Önce runtime kurulmalı (RUNTIME KUR)."
            return
        }

        statusText.text = "Durum: Başlatılıyor -> ${exe.name}"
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
                    statusText.text = "Durum: Oyun kapandı (kod: $exitCode)"
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "Hata: ${e.message}"
                }
            }
        }
    }
}
