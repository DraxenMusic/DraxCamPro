package com.draxcam.pro

/** nombre, saturación, contraste, brillo, calidez */
object Filters {
    private val data = """Normal,1,1,0,0;Clarendon,1.3,1.2,0,-.04;Gingham,.85,.92,.05,.02;Moon,0,1.1,.06,0
Lark,1.12,.95,.06,-.03;Reyes,.75,.85,.1,.06;Juno,1.3,1.12,0,.07;Slumber,.66,.95,.04,.07;Crema,.85,.95,.04,.03
Ludwig,.92,1.05,.04,.03;Aden,.8,.9,.08,.02;Perpetua,1.08,.95,.05,-.06;Amaro,1.25,.92,.08,-.02;Mayfair,1.12,1.08,.04,.05
Rise,.95,.92,.08,.08;Hudson,1.05,1.15,.04,-.1;Valencia,1.08,1.05,.05,.08;X-Pro II,1.3,1.3,-.03,.06;Sierra,.85,.88,.06,.04
Willow,.05,.92,.1,.03;Lo-Fi,1.35,1.4,-.02,.02;Inkwell,0,1.2,.03,0;Hefe,1.3,1.22,-.02,.08;Nashville,1.1,1.1,.07,.09
Sutro,.75,1.2,-.07,.05;Toaster,1.05,1.3,-.02,.14;Walden,1.15,.92,.09,-.03;1977,1.1,.9,.1,.1;Kelvin,1.2,1.15,.03,.18
Maven,.95,1.08,.02,.04;Stinson,.85,.85,.11,.02;Vesper,.88,1.05,.03,.06;Earlybird,.82,1.1,.04,.12;Brannan,.7,1.35,.02,.07"""
    val all = data.split(';', '\n').map { it.split(',') }
    val names = all.map { it[0] }

    /** Matriz 3x4 por filas (RGB + desplazamiento), mezclada con la identidad según k (0..1). */
    fun matrix(i: Int, k: Float): FloatArray {
        val (s, c, b, w) = all[i].drop(1).map { it.toFloat() }
        val lum = floatArrayOf(.2126f, .7152f, .0722f)
        val gain = floatArrayOf(1 + w, 1f, 1 - w)
        return FloatArray(12) { n ->
            val row = n / 4; val col = n % 4
            val id = if (row == col) 1f else 0f
            val v = if (col == 3) .5f * (1 - c) + b
                    else gain[row] * c * (lum[col] * (1 - s) + if (row == col) s else 0f)
            id + (v - id) * k
        }
    }
}
