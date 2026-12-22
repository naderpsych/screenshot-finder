package com.nader.screenfinder

import com.nader.screenfinder.scan.*
import com.nader.screenfinder.data.TopicStamp
import org.junit.Assert.*
import org.junit.Test

class TopicsTest {
    private fun row(id:Int, text:String, app:String="Facebook", manual:String?=null, primary:String?=null) =
        Topics.entry(TopicStamp(id.toLong(),primary,null,null,app,manual,false,3,text.length),Ocr.norm(text))
    @Test fun growAndShrinkAcrossApps() {
        val jobs=listOf("Chrome","WhatsApp","Facebook","Instagram").mapIndexed { i,app ->
            row(i,"דרושים פסיכולוגים",app)
        }
        val small=Topics.build(jobs.take(3))
        assertEquals(3,small.parents["פסיכולוגיה"]?.size)
        assertFalse(small.children["פסיכולוגיה"].orEmpty().containsKey("נושא · דרושים"))
        val full=Topics.build(jobs)
        assertEquals(4,full.children["פסיכולוגיה"]?.get("נושא · דרושים")?.size)
        assertEquals(4,full.classified)
        assertEquals(4,full.children["דרושים"]?.get("נושא · פסיכולוגיה")?.size)
        assertEquals(4,Topics.build((1..4).map { row(it,"hiring software developer","Chrome") })
            .children["טכנולוגיה"]?.get("נושא · דרושים")?.size)
    }
    @Test fun groupAliasesAndManualLock() {
        val entries=listOf("פצי","פצ״י","פסיכולוגים צעירים","פצ״י - פסיכולוגים צעירים")
            .mapIndexed { i,label -> row(i,label+"\nפרסום") }
        val index=Topics.build(entries+row(6,"פצי דרושים",manual="אישי")+row(7,"פציעה"))
        assertEquals(4,index.children["פסיכולוגיה"]?.get("קבוצה · פצ״י")?.size)
        assertEquals(setOf(6L),index.parents["אישי"])
        assertEquals(setOf(7L),index.parents["לא מסווג"])
    }
    @Test fun repeatedOtherGroup() {
        val items=(1..4).map { row(it,"קבוצת חובבי השטח\nטיולים") }
        assertEquals(4,Topics.build(items).children["טיולים"]?.get("קבוצה · חובבי השטח")?.size)
    }
}
