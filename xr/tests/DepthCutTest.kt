package cn.toside.music.mobile.xr

private const val SIDE = CoverField.SIDE

private fun field(sample: (Int,Int) -> Int) =
    ByteArray(SIDE*SIDE) { sample(it%SIDE,it/SIDE).toByte() }

private fun cut(input: ByteArray): BooleanArray {
    val copy = input.copyOf()
    val result = checkNotNull(DepthCut.find(input))
    check(result.size == input.size && input.contentEquals(copy))
    check(result.contentEquals(DepthCut.find(input)))
    return result
}

fun main() {
    check(DepthCut.find(ByteArray(9)) == null)
    check(DepthCut.find(field { _,_ -> 255 }) == null)
    check(DepthCut.find(field { x,y -> x+y }) == null)
    check(DepthCut.find(field { _,y -> ((y-58)*25).coerceIn(0,255) }) == null)
    check(DepthCut.find(field { x,y -> if ((x+y)%2 == 0) 255 else 0 }) == null)
    check(DepthCut.find(field { x,y -> if (x in 40..53 && y in 50..63) 255 else 0 }) == null)

    // Keep the entire connected subject, including its lower-contrast shaded
    // side and a thin strand. Ignore a bright spot and the nearer smooth floor.
    val subject = field { x,y ->
        when {
            y >= 90 -> (y-90)*7
            x in 37..94 && y in 20..69 -> 110+2*(x-37)
            x in 15..36 && y == 42 -> 120
            x in 6..12 && y in 8..19 -> 255
            else -> 0
        }
    }
    val mask = cut(subject)
    check(mask[42*SIDE+15] && mask[45*SIDE+37] && mask[45*SIDE+94])
    check(mask.indices.none { mask[it] && (it/SIDE >= 90 || it%SIDE < 15) })
    check(mask.indices.all { subject[it].toInt() == 0 || it/SIDE >= 90 ||
        it%SIDE < 15 || mask[it] })

    // Frame touching all four sides. The large opening must stay in the back.
    val window = cut(field { x,y -> if (x in 15..110 && y in 17..106) 5 else 180 })
    check(window[0] && window.last() && !window[60*SIDE+60])
    check(window[17*SIDE+14] && !window[17*SIDE+15])

    // A sharp depth step can be off centre and have no enclosing contour.
    val wall = cut(field { x,_ -> if (x < 41) 212 else 15 })
    check(wall.indices.all { wall[it] == (it%SIDE < 41) })

    // A narrow appendage can drop below the principal contour and briefly
    // disappear behind a horizontal line. Bridge that gap, not the horizon.
    val strand=cut(field { x,y ->
        when {
            x in 30..85 && y in 24..74 -> 190
            x==50 && y in 75..92 && y !in 81..82 -> 55
            y>=95 -> (y-95)*6
            else -> 8
        }
    })
    check((75..92).all { strand[it*SIDE+50] })
    check((75..92).none { strand[it*SIDE+57] })
    check(strand.indices.none { strand[it] && it/SIDE>=95 })
    println("PASS depth cuts, connected silhouette, distant opening and smooth fallbacks")
}
