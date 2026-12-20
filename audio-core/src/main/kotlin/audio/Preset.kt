package audio

/** Fields 0..2 match the 1.3 preset format. Never deserialize a partially valid preset into UI state. */
data class Preset(
    val value: Float,
    val extra: Float,
    val repeats: Int,
    val bandCount: Int,
    val bands: List<EqBand>,
    val knobs: Knobs,
    val tuning: Tuning = Tuning(),
    val dynamics: Dynamics = Dynamics(),
    val hold: Int = 4
) {
    fun encode(): String = listOf(
        listOf(value,extra,repeats,bandCount).joinToString(","),
        bands.joinToString(";") { listOf(it.frequency,it.gain,it.q,it.type).joinToString(",") },
        knobs.encode(),
        with(tuning) { listOf(scale.name,root,concertA,responseMs,preserve,formants).joinToString(",") },
        with(dynamics) { (listOf(lowHz,highHz)+bands.flatMap { listOf(it.threshold,it.ratio,it.makeup) }).joinToString(",") },
        hold.toString()
    ).joinToString("|")

    companion object {
        fun decode(effect: Effect, data: String): Preset {
            require(data.length<=8192)
            val fields = data.split('|')
            require(fields.size in 2..3 || fields.size==6)
            val head = fields[0].split(',')
            val value = head[0].toFloat()
            val extra = head[1].toFloat()
            val repeats = head[2].toInt()
            val count = head[3].toInt()
            require(value in effect.min..effect.max && extra in -60f..18f && repeats in 1..12 && count in listOf(10,20))
            val bands = fields[1].split(';').map {
                val b = it.split(',')
                EqBand(b[0].toFloat(),b[1].toFloat(),b[2].toFloat(),b[3].toInt()).also { band ->
                    require(band.frequency in 15f..22000f && band.gain in -24f..24f && band.q in .2f..12f && band.type in 0..4)
                }
            }
            require(bands.size in 1..20 && (effect!=Effect.GRAPHIC || bands.size==20))
            val knobs = Knobs.decode(fields.getOrNull(2))
            require(knobs.wet in 0f..1f && knobs.feedback in -.95f.. .95f && knobs.attack in .1f..200f &&
                knobs.release in 5f..1000f && knobs.knee in 0f..36f && knobs.ratio in 1f..20f &&
                knobs.time in .1f..10f && knobs.decay in 0f..10f)
            if (effect==Effect.MATRIX) require(knobs.points.size==4 && knobs.points.all { it in -2f..2f })
            if (effect==Effect.PHASER) require(knobs.feedback in -.9f.. .9f)
            val tuning = fields.getOrNull(3)?.split(',')?.let {
                Tuning(Scale.valueOf(it[0]),it[1].toInt(),it[2].toFloat(),it[3].toFloat(),it[4].toBooleanStrict(),it[5].toFloat())
            } ?: Tuning()
            val dynamics = fields.getOrNull(4)?.split(',')?.map(String::toFloat)?.let {
                require(it.size==11)
                Dynamics(it[0],it[1],List(3) { j -> BandControl(it[2+j*3],it[3+j*3],it[4+j*3]) })
            } ?: Dynamics()
            val hold = fields.getOrNull(5)?.toInt() ?: 4
            require(hold in 1..64)
            return Preset(value,extra,repeats,count,bands,knobs,tuning,dynamics,hold)
        }
    }
}
