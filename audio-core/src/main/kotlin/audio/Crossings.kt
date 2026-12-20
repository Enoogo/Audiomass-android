package audio

import kotlin.math.*

/** Search both sides of the requested boundary in the selected source.
 * Respect clip edges, including a half-open selection ending exactly at c.end. */
fun Reader.zeroCrossing(c: Clip, frame: Long, channel: Int=0): Long {
    require(channel in 0..1)
    if (frame<=c.start || frame>=c.end) return frame
    val radius=RATE/125L
    val start=max(c.start,frame-radius-1)
    val n=(min(c.end-frame,radius+1)+frame-start).toInt()
    val x=FloatArray(2*n)
    read(c.source,c.offset+(start-c.start),n,x)
    var nearest=frame
    var distance=radius+1
    for (i in 1 until n) {
        val a=x[(i-1)*2+channel]
        val b=x[i*2+channel]
        val d=abs(start+i-frame)
        if (d<distance && (b==0f || a<0f && b>0f || a>0f && b<0f)) {
            nearest=start+i
            distance=d
        }
    }
    return nearest
}

fun Reader.snapSelection(c: Clip, span: Span, channel: Int=0): Span {
    val left=zeroCrossing(c,span.start,channel)
    val right=zeroCrossing(c,span.end,channel)
    return if (left<right) Span(left,right) else span
}
