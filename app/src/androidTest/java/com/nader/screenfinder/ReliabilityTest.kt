package com.nader.screenfinder

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.nader.screenfinder.data.*
import com.nader.screenfinder.scan.Ocr
import com.nader.screenfinder.scan.Scanner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class ReliabilityTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val perm: GrantPermissionRule =
        GrantPermissionRule.grant(android.Manifest.permission.READ_EXTERNAL_STORAGE)

    @Test fun installerCleanup() {
        val root=File(ctx.cacheDir,"cleanup-test")
        val updates=File(root,"updates").apply { mkdirs() }
        try {
            val old=File(updates,"Screenote-20005.apk").apply { writeText("old") }
            val future=File(updates,"Screenote-20010.apk").apply { writeText("new") }
            val other=File(updates,"file.db").apply { writeText("other") }
            val log=Updates.cleanup(root,20009)
            assertTrue(log.single().contains("Screenote-20005.apk"))
            assertFalse(old.exists())
            assertTrue(future.exists())
            assertTrue(other.exists())
        } finally { root.deleteRecursively() }
    }

    @Test fun channelFiltering() {
        val digest = "a".repeat(64)
        val json = """[{"tag_name":"v100"},{"tag_name":"fast-20010","assets":[{"name":"Screenote-Fast.apk","size":307000000,"digest":"sha256:$digest"}]}]"""
        assertEquals(20010, Updates.parse(json)?.version)
        val both = json.replace("307000000", "123").replace("Fast.apk", "Fast-arm64.apk").replace("}]}]", "}," + json.substringAfter("assets\":["))
        assertEquals(123L, Updates.parse(both, true)?.size)
        assertEquals(307000000L, Updates.parse(both, false)?.size)
        assertTrue(InstallResult.explain(android.content.pm.PackageInstaller.STATUS_FAILURE_CONFLICT).contains("התנגשות"))
        assertNull(Updates.parse(json.replace("20010", "20009")))
    }

    @Test fun databaseBehaviour(): Unit = runBlocking {
        val db = Db.temporary(ctx, "test.db")
        try {
            val dao = db.dao()
            val rows = (1L..1050L).map { Shot(it, "test$it", it, norm = "החתול القطة",
                category = if (it == 1L) "B" else "A") }
            dao.insertAll(rows)
            assertEquals(1050, dao.browse(null).size)
            assertEquals(1049, dao.search(SearchTerms.build("חתול")!!, "A").size)
            assertEquals(1, dao.search(SearchTerms.build("قطة")!!, "B").size)
            dao.saveQuick(4, "Dual post", "dual post", "A", null, "C")
            assertEquals(4L, dao.browse("C").single().id)
            assertEquals(4L, dao.search("dual*", "C").single().id)
            assertEquals(1, dao.cats().single { it.category == "C" }.cnt)
            dao.setUserCat(4, "A")
            assertTrue(dao.browse("C").isEmpty())
            dao.update(rows[3])
            dao.setUserCat(1, "manual")
            dao.saveQuick(1, "cake", "cake", "auto", null)
            assertEquals("manual", dao.one(1)?.category)
            assertEquals(1L, dao.needDeep(1).single().id)
            dao.retryOne(1)
            assertEquals(1L, dao.priority()?.id)
            dao.saveScan(rows.first().copy(category = "auto", scanned = true, deepDone = true))
            assertEquals("manual", dao.one(1)?.category)
            assertEquals(1050,dao.stats().total)
            dao.update(rows[5].copy(scanned=true, layoutVersion=1,category="מתכונים",sourceApp="Facebook"))
            assertEquals(6L,dao.oldRecipes(0).single().id)
            dao.fixRecipe(6,"לא מסווג",null,null)
            assertTrue(dao.oldRecipes(0).isEmpty())
            assertEquals("Facebook",dao.browse("לא מסווג").single().sourceApp)
            dao.update(rows[6].copy(scanned=true,layoutVersion=2,text="Create story ExampleNews",norm="create story examplenews",sourceApp="Facebook",source="ExampleNews"))
            assertEquals(7L,dao.oldTrays(0).single().id)
            assertEquals(7L,dao.search("examplenews*").single().id)
            dao.setUserCat(7,"manual")
            dao.focusTray(7,"central",null,"new",null)
            assertTrue(dao.search("examplenews*").isEmpty())
            assertEquals("manual",dao.one(7)?.category)
            assertEquals(7L,dao.search("central*").single().id)
            assertTrue(dao.oldTrays(0).isEmpty())
            dao.update(rows[7].copy(scanned=true,deepDone=true,norm="example.com",category="example.com",source="example.com"))
            dao.update(rows[8].copy(scanned=true,category="כתבות · מאקו",source="מאקו"))
            dao.update(rows[9].copy(scanned=true,category="example.com",source="example.com",userCat="example.com"))
            com.nader.screenfinder.scan.Articles.regroup(db)
            assertEquals("כתבות",dao.one(9)?.category)
            assertEquals("לא מסווג",dao.one(8)?.category)
            assertEquals(true,dao.one(8)?.deepDone)
            assertTrue(dao.search("example*").any { it.id==8L })
            assertEquals("example.com",dao.one(10)?.category)
            val cache = com.nader.screenfinder.scan.Topics.Cache()
            assertTrue(cache.refresh(dao,false).parents["manual"].orEmpty().contains(7L))
            dao.setUserCat(7,"changed")
            assertTrue(cache.refresh(dao,false).parents["changed"].orEmpty().contains(7L))
            dao.markFailed(1050)
            assertEquals(1049L, dao.unscanned(1).single().id)
            dao.retryFailed()
            assertEquals(1050L, dao.unscanned(1).single().id)
        } finally {
            db.close()
            ctx.deleteDatabase("test.db")
        }
    }

    @Test fun longImageAndRestore(): Unit = runBlocking {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Screenshot_20241101_120000_Demo.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Screenshots")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
        val file = File(ctx.cacheDir, "roundtrip.db")
        val dao = Db.get(ctx).dao()
        val id = android.content.ContentUris.parseId(uri)
        try {
            val bmp = Bitmap.createBitmap(1080, 5200, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 56f }
            canvas.drawText("First chocolate recipe", 60f, 200f, paint)
            canvas.drawText("Last vanilla recipe", 60f, 5040f, paint)
            ctx.contentResolver.openOutputStream(uri)!!.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
            kotlinx.coroutines.withTimeout(12000L) {
                while (Scanner.list(ctx).none { it.id==id }) kotlinx.coroutines.delay(250)
            }
            val details=photoDetails(ctx,id)
            assertTrue(details.toString(),details["שם הקובץ"].orEmpty().contains("Demo"))
            assertEquals("image/png",details["סוג הקובץ"])
            assertTrue(details.toString(),details["תיקייה"].orEmpty().contains("Screenshots"))
            assertTrue(details.toString(),details.containsKey("גודל הקובץ"))
            assertTrue(details.toString(),details["רוחב × גובה"].orEmpty().contains("1080 × 5200"))
            val text = Ocr.read(ctx, id, 650).first.lowercase()
            assertTrue(text, "chocolate" in text && "vanilla" in text)
            Scanner.diff(ctx, dao)
            dao.setUserCat(id, "original")
            dao.saveQuick(id,"saved example","saved example","manual",null)
            if (android.os.Build.VERSION.SDK_INT>=29) {
                val copy=checkNotNull(LocalBackup.save(ctx,false))
                try {
                    dao.delete(listOf(id))
                    assertTrue(Backup.import(ctx,copy).startsWith(Backup.RESTORED))
                    assertEquals("saved example",dao.one(id)?.text)
                    assertTrue(dao.one(id)?.scanned==true)
                    assertEquals("original",dao.one(id)?.userCat)
                } finally { ctx.contentResolver.delete(copy,null,null) }
            }
            val backup = Uri.fromFile(file)
            val result = Backup.export(ctx, backup)
            assertTrue(result, result.contains("נשמר") && !result.contains("נכשלה"))
            dao.delete(listOf(id))
            val restored = Backup.import(ctx, backup)
            assertTrue(restored, restored.contains("הסתיים"))
            assertEquals("original", dao.one(id)?.userCat)
            dao.setUserCat(id, "new")
            Backup.import(ctx, backup)
            assertEquals("new", dao.one(id)?.userCat)
            file.writeBytes(ByteArray(8192))
            assertTrue(Backup.import(ctx, backup).contains("נכשלה"))
            assertEquals("new", dao.one(id)?.userCat)
        } finally {
            ctx.contentResolver.delete(uri, null, null)
            dao.delete(listOf(id))
            file.delete()
        }
    }
}
