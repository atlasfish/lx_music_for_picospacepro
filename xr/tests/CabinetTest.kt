package cn.toside.music.mobile.xr

import kotlin.math.*

private fun record(id: Int, album: String, artist: String="Band", cover: String="") =
    Song("id$id","list","Song $id",artist,album,cover,"01:34",id)

private fun collection() {
    val lead=record(21,"First")
    val other=record(9," Second ")
    val extra=record(17," first ","BAND","cover-url")
    val groups=albumsFor(listOf(lead,other,extra,record(7,"first","Other"),
        record(18,""),record(19,""),record(22,"未知专辑"),record(23,"未知专辑")))
    check(groups.size==7 && groups[0].jacket===extra)
    check(groups[0].songs[0]===lead && groups[0].songs[1].later==17)
    check(groups[1].songs.single()===other)
    for (n in listOf(0,1,3,7,8,13,14,15,27,28,29,1001)) {
        val all=albumsFor(List(n) { record(it,"Album $it") })
        val pages=albumPageCount(n)
        check((0 until pages).flatMap { albumPage(all,it) }==all)
        check(albumPage(all,0).size==minOf(14,n))
        check(albumPage(all,pages+1)==albumPage(all,pages-1))
        check(albumPage(all,-1)==albumPage(all,0))
    }
    println("PASS album groups, missing tags, queue identity, 0-1001 albums and final page")
}

private fun cabinets() {
    var slots=0
    for (n in 1..CABINET_PAGE) {
        val layout=cabinetLayout(n)
        check(layout.slots.size==n && (layout.divider!=null)==(n>7))
        check(layout.bottom>=.046f-1e-6f && layout.top<=.378f)
        val outer=layout.halfArc/layout.radius
        check((layout.radius+.032f)*sin(outer)<.584f)
        check(-.012f+layout.radius-(layout.radius-.010f)*cos(outer)<CABINET_CLEAR)
        val rows=layout.slots.groupBy { it.position.y }
        for (row in rows.values) {
            check(abs(row.sumOf { it.position.x.toDouble() })<.00001)
            for ((a,b) in row.zipWithNext()) {
                val horizontal=hypot(a.position.x-b.position.x,a.position.z-b.position.z)
                check(horizontal> .204f*a.scale+.008f)
            }
        }
        for ((i,slot) in layout.slots.withIndex()) {
            slots++
            val p=slot.position
            val radius=.0985f*slot.scale
            check(abs(p.x)+radius<.584f)
            check(p.y-radius>=layout.bottom+.0149f && p.y+radius<=layout.top-.0149f)
            layout.divider?.let { check(abs(p.y-it)>=radius+.0099f) }
            check(p.x*slot.yaw<=0f && abs(slot.yaw)<28f)
            for (yaw in listOf(-175f,-85f,0f,55f,130f)) for (pitch in listOf(0f,27f,40f)) {
                val pose=DeckPose(DeckPoint(.13f,-.13f,.065f),yaw,pitch).bounded()
                val m=DeckMotion(pose)
                check(m.beginSleeve(i,p))
                check(m.drag(.25f,.25f,0f,true))
                check(abs(m.cursor.x-p.x)<.001f && abs(m.cursor.y-p.y)<.001f)
                val dx=(pose.platter.x-m.cursor.x)/.000132f/32
                val dy=(m.cursor.y-pose.platter.y)/.000132f/32
                repeat(32) { check(m.drag(dx,dy,0f,true)) }
                check(m.release()==DeckRelease.DROP)
                check(m.release()==DeckRelease.NONE && m.pose==pose)
                for (target in listOf(inspectionPose,JacketPose(pose.snap,1f,pose.sleevePitch,0f))) {
                    check(slot.travel(target,0f,pose)==slot.rest())
                    for (step in 0..48) {
                        val t=step/48f
                        val v=slot.travel(target,t,pose)
                        val a=v.pitch*.017453293f
                        val b=v.yaw*.017453293f
                        val ex=v.scale*(.0985f*abs(cos(b))+.005f*abs(sin(b)))
                        val ey=v.scale*(.0985f*abs(cos(a))+.005f*abs(sin(a)))
                        val ez=v.scale*(.0985f*(abs(sin(b))+abs(sin(a)))+.005f*abs(cos(a)))
                        check(abs(v.point.x)+ex<.5841f && v.point.y+ey<.389f)
                        check(abs(v.point.z)+ez<.3521f) { "Depth overflow $v to $target at $t" }
                        if (t<.34f) {
                            check(p.x==v.point.x && p.y==v.point.y && v.point.z>=p.z)
                        } else if (v.point.y+ey>layout.bottom) {
                            // A 10 mm lip traced along the inside of the curved front.
                            val edge=minOf(abs(v.point.x)+ex,.569f)
                            val front=1.048f-sqrt(1.05f*1.05f-edge*edge)
                            check(v.point.z-ez>front) { "Crossed cabinet $v to $target at $t" }
                        }
                    }
                }
            }
        }
    }
    println("PASS all $slots shelf positions, grab and drop, edge clearances, angled deck and inspection paths")
}

fun main() {
    collection()
    cabinets()
}
