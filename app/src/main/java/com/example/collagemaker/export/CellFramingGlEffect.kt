package com.example.collagemaker.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.opengl.GLES20
import android.opengl.GLUtils
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.example.collagemaker.canvas.CellMatrixEngine
import com.example.collagemaker.canvas.CellTransform
import com.example.collagemaker.canvas.Matrix2D
import com.example.collagemaker.layout.ResolvedCell
import com.example.collagemaker.layout.toAndroidPath

/**
 * Media3 OpenGL ES effect that frames a video slot using the exact same
 * [CellMatrixEngine] inverse affine transform and [ResolvedCell] path mask
 * (rounded rects, diagonal cuts, chevrons, diamonds, custom dragged edges)
 * used by [com.example.collagemaker.canvas.CollageCanvas] and image export.
 */
@UnstableApi
class CellFramingGlEffect(
    private val cell: ResolvedCell,
    private val transform: CellTransform,
    private val outputWidth: Int,
    private val outputHeight: Int
) : GlEffect {

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return CellFramingGlShaderProgram(
            cell = cell,
            transform = transform,
            outputWidth = outputWidth,
            outputHeight = outputHeight,
            useHdr = useHdr
        )
    }
}

@UnstableApi
private class CellFramingGlShaderProgram(
    private val cell: ResolvedCell,
    private val transform: CellTransform,
    private val outputWidth: Int,
    private val outputHeight: Int,
    useHdr: Boolean
) : BaseGlShaderProgram(useHdr, /* inputTexturePoolCapacity= */ 1) {

    private val glProgram: GlProgram
    private var maskTexId: Int = 0
    private var inputWidthPx: Float = 1f
    private var inputHeightPx: Float = 1f
    private var inverseMatrix: Matrix2D = Matrix2D()

    init {
        glProgram = try {
            GlProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        glProgram.setBufferAttribute(
            "aFramePosition",
            GlUtil.getNormalizedCoordinateBounds(),
            GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
        )
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        inputWidthPx = inputWidth.toFloat().coerceAtLeast(1f)
        inputHeightPx = inputHeight.toFloat().coerceAtLeast(1f)

        val forward = CellMatrixEngine.buildMatrix(
            transform = transform,
            cellRect = cell.bounds,
            bitmapWidth = inputWidthPx,
            bitmapHeight = inputHeightPx
        )
        inverseMatrix = forward.invert() ?: Matrix2D()

        if (maskTexId == 0) {
            maskTexId = uploadShapeMaskTexture(cell, outputWidth, outputHeight)
        }

        return Size(outputWidth, outputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            glProgram.use()
            glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, /* texUnitIndex= */ 0)
            glProgram.setSamplerTexIdUniform("uMaskSampler", maskTexId, /* texUnitIndex= */ 1)
            glProgram.setFloatsUniform("uOutputSize", floatArrayOf(outputWidth.toFloat(), outputHeight.toFloat()))
            glProgram.setFloatsUniform("uInputSize", floatArrayOf(inputWidthPx, inputHeightPx))
            // Inverse matrix rows: x' = a*x + c*y + tx, y' = b*x + d*y + ty
            glProgram.setFloatsUniform(
                "uInvRowX",
                floatArrayOf(inverseMatrix.a, inverseMatrix.c, inverseMatrix.tx)
            )
            glProgram.setFloatsUniform(
                "uInvRowY",
                floatArrayOf(inverseMatrix.b, inverseMatrix.d, inverseMatrix.ty)
            )
            glProgram.bindAttributesAndUniforms()

            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glClearColor(0f, 0f, 0f, 0f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, /* first= */ 0, /* count= */ 4)
            GlUtil.checkGlError()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        if (maskTexId != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(maskTexId), 0)
            maskTexId = 0
        }
        try {
            glProgram.delete()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    private fun uploadShapeMaskTexture(cell: ResolvedCell, width: Int, height: Int): Int {
        val maskBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(maskBitmap)
            canvas.drawColor(Color.TRANSPARENT)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.WHITE
            }
            canvas.drawPath(cell.shape.toAndroidPath(), paint)

            val texIds = IntArray(1)
            GLES20.glGenTextures(1, texIds, 0)
            val texId = texIds[0]
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, maskBitmap, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GlUtil.checkGlError()
            texId
        } finally {
            maskBitmap.recycle()
        }
    }

    companion object {
        private const val VERTEX_SHADER = """
            attribute vec4 aFramePosition;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aFramePosition;
                vTexCoord = (aFramePosition.xy + 1.0) * 0.5;
            }
        """

        private const val FRAGMENT_SHADER = """
            precision highp float;
            uniform sampler2D uTexSampler;
            uniform sampler2D uMaskSampler;
            uniform vec2 uOutputSize;
            uniform vec2 uInputSize;
            uniform vec3 uInvRowX;
            uniform vec3 uInvRowY;
            varying vec2 vTexCoord;

            void main() {
                // Convert GL bottom-left UV to Android Y-down canvas coords.
                vec2 maskUv = vec2(vTexCoord.x, 1.0 - vTexCoord.y);
                float maskAlpha = texture2D(uMaskSampler, maskUv).a;
                if (maskAlpha < 0.004) {
                    gl_FragColor = vec4(0.0, 0.0, 0.0, 0.0);
                    return;
                }

                float canvasX = vTexCoord.x * uOutputSize.x;
                float canvasY = (1.0 - vTexCoord.y) * uOutputSize.y;

                // Map canvas pixel into upright video bitmap pixel space.
                float bx = uInvRowX.x * canvasX + uInvRowX.y * canvasY + uInvRowX.z;
                float by = uInvRowY.x * canvasX + uInvRowY.y * canvasY + uInvRowY.z;

                vec2 srcUv = vec2(bx / uInputSize.x, 1.0 - (by / uInputSize.y));
                if (srcUv.x < 0.0 || srcUv.x > 1.0 || srcUv.y < 0.0 || srcUv.y > 1.0) {
                    gl_FragColor = vec4(0.0, 0.0, 0.0, 0.0);
                    return;
                }

                vec4 color = texture2D(uTexSampler, srcUv);
                // Output straight alpha so Media3's compositor blends cell edges cleanly.
                gl_FragColor = vec4(color.rgb, maskAlpha);
            }
        """
    }
}
