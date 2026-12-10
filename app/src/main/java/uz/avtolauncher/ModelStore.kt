package uz.avtolauncher

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Madinaning o'zbekcha nutq modeli (~50 MB) ilova bilan birga kelmaydi:
 * birinchi marta internetdan bir marta yuklanadi va ilova yangilanganda ham saqlanib qoladi.
 */
object ModelStore {
    @Volatile private var busy = false
    private val waiters = ArrayList<(File?) -> Unit>()
    /** Yuklash foizi (0..100), -1 — yuklanmayapti. */
    @Volatile var progress = -1
        private set
    private val main = Handler(Looper.getMainLooper())

    private fun ok(dir: File?) = dir != null && File(dir, "am/final.mdl").exists() && File(dir, "conf/mfcc.conf").exists()

    /** Tayyor model papkasi (yo'q bo'lsa — null). */
    fun ready(ctx: Context): File? {
        // Oldingi versiyalar modelni shu yerga ochgan — qayta yuklamaslik uchun
        val ext = ctx.getExternalFilesDir(null)
        for (old in listOf(ext?.let { File(it, "model-uz/model-uz") }, ext?.let { File(it, "model-uz") })) {
            if (ok(old)) return old
        }
        val mine = File(ctx.filesDir, "model-uz")
        return if (ok(mine)) mine else null
    }

    /** Fon oqimida yuklab, ochib beradi. Natija asosiy oqimda: papka yoki null (internet yo'q). */
    fun ensure(ctx: Context, cb: (File?) -> Unit) {
        ready(ctx)?.let { cb(it); return }
        // Yuklash allaqachon ketayotgan bo'lsa — tugashini kutamiz (darhol "yo'q" demaymiz)
        synchronized(waiters) { waiters.add(cb) }
        if (busy) return
        busy = true
        val app = ctx.applicationContext
        Thread({
            var res: File? = null
            try {
                Diag.log("Madina: nutq modeli internetdan yuklanmoqda (bir marta, ~50 MB)…")
                val zip = File(app.filesDir, "model-uz.zip")
                progress = 0
                if (Dl.fetch(Dl.MODEL_URL, zip) { progress = it }) {
                    val tmp = File(app.filesDir, "model-uz.tmp")
                    tmp.deleteRecursively()
                    tmp.mkdirs()
                    ZipInputStream(zip.inputStream().buffered()).use { z ->
                        while (true) {
                            val e = z.nextEntry ?: break
                            val f = File(tmp, e.name)
                            if (!f.canonicalPath.startsWith(tmp.canonicalPath)) continue
                            if (e.isDirectory) f.mkdirs() else {
                                f.parentFile?.mkdirs()
                                f.outputStream().use { o -> z.copyTo(o) }
                            }
                        }
                    }
                    val dst = File(app.filesDir, "model-uz")
                    dst.deleteRecursively()
                    if (tmp.renameTo(dst) && ok(dst)) {
                        zip.delete()
                        res = dst
                        Diag.log("Madina: nutq modeli yuklandi")
                    }
                }
            } catch (e: Exception) {
                Diag.log("Madina: model yuklanmadi: $e")
            }
            busy = false
            progress = -1
            main.post {
                val list = synchronized(waiters) { ArrayList(waiters).also { waiters.clear() } }
                list.forEach { it(res) }
            }
        }, "model-load").start()
    }
}
