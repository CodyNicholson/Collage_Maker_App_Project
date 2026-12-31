package com.example.collagemaker.canvas

import android.graphics.Matrix

fun Matrix2D.toAndroidMatrix(out: Matrix = Matrix()): Matrix {
    out.setValues(toRowMajor3x3())
    return out
}
