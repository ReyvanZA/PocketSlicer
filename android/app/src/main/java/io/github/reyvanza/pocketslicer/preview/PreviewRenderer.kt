package io.github.reyvanza.pocketslicer.preview

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.ceil

class PreviewRenderer : GLSurfaceView.Renderer {

    @Volatile var plate: PlatePreview? = null

    @Volatile var toolpaths: ToolpathView? = null

    @Volatile var lineWidth: Float = 2f

    @Volatile var camera: OrbitCamera = OrbitCamera()

    @Volatile var selection: CopySelection? = null

    @Volatile var palette: PreviewPalette = PreviewPalette.LIGHT

    @Volatile var aspect: Float = 1f
        private set

    private var meshProgram = 0
    private var lineProgram = 0
    private var toolpathProgram = 0
    private val buffers = IntArray(4)
    private var uploaded: PlatePreview? = null
    private var uploadedToolpaths: GcodePreview? = null
    private var bedOf: FloatArray? = null
    private var bedHeightOf = 0f
    private val lineWidthRange = floatArrayOf(1f, 1f)
    private var bedFill: FloatBuffer? = null
    private var bedFillCount = 0
    private var lines: FloatBuffer? = null
    private var lineCount = 0
    private var gridLines = 0
    private var labels: FloatBuffer? = null
    private var labelCount = 0

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        meshProgram = program(MESH_VS, MESH_FS)
        lineProgram = program(LINE_VS, LINE_FS)
        toolpathProgram = program(TOOLPATH_VS, TOOLPATH_FS, color = true)
        GLES30.glGenBuffers(4, buffers, 0)
        GLES30.glGetFloatv(GLES30.GL_ALIASED_LINE_WIDTH_RANGE, lineWidthRange, 0)
        uploaded = null
        uploadedToolpaths = null
        bedOf = null
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        aspect = if (height > 0) width.toFloat() / height else 1f
    }

    override fun onDrawFrame(gl: GL10?) {
        val pal = palette
        GLES30.glClearColor(pal.background[0], pal.background[1], pal.background[2], 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        val tp = toolpaths
        val p = plate
        if (tp == null && uploadedToolpaths != null) {
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[2])
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, 0, null, GLES30.GL_STATIC_DRAW)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[3])
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, 0, null, GLES30.GL_STATIC_DRAW)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
            uploadedToolpaths = null
        }
        if (tp == null && p == null) return
        if (p != null && uploaded !== p) upload(p)
        if (tp != null && uploadedToolpaths !== tp.gcode) uploadToolpaths(tp.gcode)
        val bedSource = tp?.gcode?.takeIf { it.bed.isNotEmpty() }
        if (bedSource != null) bed(bedSource.bed, bedSource.height) else if (p != null) bed(p.bed, p.height) else bed(NO_BED, 0f)
        val cam = camera
        val view = cam.viewMatrix()
        val proj = cam.projectionMatrix(aspect, if (tp != null) sceneRadius(tp.gcode) else sceneRadius(p!!))
        val mvp = Mat4.multiply(proj, view)

        GLES30.glUseProgram(lineProgram)
        val lineMvp = GLES30.glGetUniformLocation(lineProgram, "uMvp")
        val lineColor = GLES30.glGetUniformLocation(lineProgram, "uColor")
        GLES30.glUniformMatrix4fv(lineMvp, 1, false, mvp, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        bedFill?.let { fill ->
            GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
            GLES30.glPolygonOffset(1f, 1f)
            GLES30.glUniform4f(lineColor, pal.bedFill[0], pal.bedFill[1], pal.bedFill[2], 1f)
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, fill.position(0))
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_FAN, 0, bedFillCount)
            GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
        }
        lines?.let { l ->
            GLES30.glLineWidth(1f.coerceIn(lineWidthRange[0], lineWidthRange[1]))
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, l.position(0))
            GLES30.glUniform4f(lineColor, pal.grid[0], pal.grid[1], pal.grid[2], 1f)
            GLES30.glDrawArrays(GLES30.GL_LINES, 0, gridLines)
            GLES30.glUniform4f(lineColor, pal.outline[0], pal.outline[1], pal.outline[2], 1f)
            GLES30.glDrawArrays(GLES30.GL_LINES, gridLines, lineCount - gridLines)
        }

        labels?.let { l ->
            GLES30.glLineWidth(2f.coerceIn(lineWidthRange[0], lineWidthRange[1]))
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, l.position(0))
            GLES30.glUniform4f(lineColor, pal.label[0], pal.label[1], pal.label[2], 1f)
            GLES30.glDrawArrays(GLES30.GL_LINES, 0, labelCount)
        }

        if (tp != null) {
            drawToolpaths(tp, mvp)
            return
        }
        if (p == null || p.meshes.isEmpty()) return
        GLES30.glUseProgram(meshProgram)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(meshProgram, "uMvp"), 1, false, mvp, 0)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(meshProgram, "uView"), 1, false, view, 0)
        val color = GLES30.glGetUniformLocation(meshProgram, "uColor")
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[0])
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, buffers[1])
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, 0)
        val sel = selection
        val uMvp = GLES30.glGetUniformLocation(meshProgram, "uMvp")
        val uView = GLES30.glGetUniformLocation(meshProgram, "uView")
        for (m in p.meshes) {
            if (m.kind != PlatePreview.Kind.PART) continue
            val picked = sel != null && sel.objectIndex == m.objectIndex && sel.copy == m.copy
            val fine = m.fits || p.bed.isEmpty()
            when {
                picked && fine -> GLES30.glUniform4f(color, 0.2f, 0.7f, 0.6f, 1f)
                picked -> GLES30.glUniform4f(color, 0.95f, 0.4f, 0.3f, 1f)
                fine -> GLES30.glUniform4f(color, 0.25f, 0.55f, 0.85f, 1f)
                else -> GLES30.glUniform4f(color, 0.93f, 0.5f, 0.2f, 1f)
            }
            val shifted = picked && (sel!!.dx != 0f || sel.dy != 0f)
            if (shifted) {
                val t = Mat4.translation(sel!!.dx, sel.dy, 0f)
                GLES30.glUniformMatrix4fv(uMvp, 1, false, Mat4.multiply(mvp, t), 0)
                GLES30.glUniformMatrix4fv(uView, 1, false, Mat4.multiply(view, t), 0)
            }
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, m.count, GLES30.GL_UNSIGNED_INT, m.first * 4)
            if (shifted) {
                GLES30.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
                GLES30.glUniformMatrix4fv(uView, 1, false, view, 0)
            }
        }
        if (p.meshes.any { it.kind == PlatePreview.Kind.NEGATIVE_VOLUME }) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glDepthMask(false)
            GLES30.glUniform4f(color, 0.4f, 0.4f, 0.45f, 0.35f)
            for (m in p.meshes) {
                if (m.kind == PlatePreview.Kind.NEGATIVE_VOLUME) {
                    GLES30.glDrawElements(GLES30.GL_TRIANGLES, m.count, GLES30.GL_UNSIGNED_INT, m.first * 4)
                }
            }
            GLES30.glDepthMask(true)
            GLES30.glDisable(GLES30.GL_BLEND)
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    private fun upload(p: PlatePreview) {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[0])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, p.vertices.limit() * 4, p.vertices.position(0), GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, buffers[1])
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, p.indices.limit() * 4, p.indices.position(0), GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        uploaded = p
    }

    private fun uploadToolpaths(g: GcodePreview) {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[2])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, g.vertices.limit(), g.vertices.position(0), GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[3])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, g.travel.limit(), g.travel.position(0), GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        uploadedToolpaths = g
    }

    private fun bed(outline: FloatArray, height: Float) {
        if (bedOf === outline && bedHeightOf == height) return
        val bedLines = BedLines.of(outline, height)
        bedFill = if (outline.size >= 6) floats(FloatArray(outline.size / 2 * 3) { i -> if (i % 3 == 2) 0f else outline[i / 3 * 2 + i % 3] }) else null
        bedFillCount = outline.size / 2
        lines = if (bedLines.points.isNotEmpty()) floats(bedLines.points) else null
        lineCount = bedLines.points.size / 3
        gridLines = bedLines.gridPoints
        val text = PlateLabels.of(outline)
        labels = if (text.isNotEmpty()) floats(text) else null
        labelCount = text.size / 3
        bedOf = outline
        bedHeightOf = height
    }

    private fun drawToolpaths(tp: ToolpathView, mvp: FloatArray) {
        val g = tp.gcode
        if (g.layerCount == 0 || g.segmentCount == 0) return
        val last = tp.lastLayer.coerceIn(0, g.layerCount - 1)
        val first = tp.firstLayer.coerceIn(0, last)
        val start = g.layerStart(first)
        val end = g.layerEnd[last]
        val travelFrom = g.travelStart(first)
        val travelTo = g.travelEnd[last]
        val drawTravel = tp.showTravel && travelTo > travelFrom
        if (end <= start && !drawTravel) return
        GLES30.glUseProgram(toolpathProgram)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(toolpathProgram, "uMvp"), 1, false, mvp, 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(toolpathProgram, "uFirstLit"), g.layerStart(last) * 2)
        GLES30.glLineWidth(lineWidth.coerceIn(lineWidthRange[0], lineWidthRange[1]))
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[2])
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, GcodePreview.VERTEX_BYTES, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 4, GLES30.GL_UNSIGNED_BYTE, true, GcodePreview.VERTEX_BYTES, 12)
        if (end > start) GLES30.glDrawArrays(GLES30.GL_LINES, start * 2, (end - start) * 2)
        if (drawTravel) {
            GLES30.glUniform1i(GLES30.glGetUniformLocation(toolpathProgram, "uFirstLit"), g.travelStart(last) * 2)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[3])
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, GcodePreview.VERTEX_BYTES, 0)
            GLES30.glVertexAttribPointer(1, 4, GLES30.GL_UNSIGNED_BYTE, true, GcodePreview.VERTEX_BYTES, 12)
            GLES30.glDrawArrays(GLES30.GL_LINES, travelFrom * 2, (travelTo - travelFrom) * 2)
        }
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private fun floats(a: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(a).also { it.position(0) }

    companion object {
        fun sceneRadius(p: PlatePreview): Float {
            val box = p.frameBox.copyOf()
            box[5] = maxOf(box[5], p.height)
            return maxOf(OrbitCamera.radius(box), 1f)
        }

        fun sceneRadius(g: GcodePreview): Float {
            val box = g.frameBox.copyOf()
            box[5] = maxOf(box[5], g.height)
            return maxOf(OrbitCamera.radius(box), 1f)
        }

        private val NO_BED = FloatArray(0)

        private fun shader(type: Int, source: String): Int {
            val s = GLES30.glCreateShader(type)
            GLES30.glShaderSource(s, source)
            GLES30.glCompileShader(s)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "Shader: " + GLES30.glGetShaderInfoLog(s) }
            return s
        }

        private fun program(vs: String, fs: String, color: Boolean = false): Int {
            val p = GLES30.glCreateProgram()
            val v = shader(GLES30.GL_VERTEX_SHADER, vs)
            val f = shader(GLES30.GL_FRAGMENT_SHADER, fs)
            GLES30.glAttachShader(p, v)
            GLES30.glAttachShader(p, f)
            GLES30.glBindAttribLocation(p, 0, "aPos")
            if (color) GLES30.glBindAttribLocation(p, 1, "aColor")
            GLES30.glLinkProgram(p)
            GLES30.glDeleteShader(v)
            GLES30.glDeleteShader(f)
            val ok = IntArray(1)
            GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
            check(ok[0] != 0) { "Program: " + GLES30.glGetProgramInfoLog(p) }
            return p
        }

        private const val MESH_VS = """#version 300 es
layout(location = 0) in vec3 aPos;
uniform mat4 uMvp;
uniform mat4 uView;
out vec3 vViewPos;
void main() {
    vViewPos = (uView * vec4(aPos, 1.0)).xyz;
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""
        private const val MESH_FS = """#version 300 es
precision highp float;
in vec3 vViewPos;
uniform vec4 uColor;
out vec4 fragColor;
void main() {
    vec3 n = normalize(cross(dFdx(vViewPos), dFdy(vViewPos)));
    vec3 toEye = normalize(-vViewPos);
    float light = 0.35 + 0.65 * abs(dot(n, toEye));
    fragColor = vec4(uColor.rgb * light, uColor.a);
}
"""
        private const val TOOLPATH_VS = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec4 aColor;
uniform mat4 uMvp;
uniform int uFirstLit;
out vec4 vColor;
void main() {
    float shade = gl_VertexID < uFirstLit ? 0.62 : 1.0;
    vColor = vec4(aColor.rgb * shade, aColor.a);
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""
        private const val TOOLPATH_FS = """#version 300 es
precision mediump float;
in vec4 vColor;
out vec4 fragColor;
void main() { fragColor = vColor; }
"""
        private const val LINE_VS = """#version 300 es
layout(location = 0) in vec3 aPos;
uniform mat4 uMvp;
void main() { gl_Position = uMvp * vec4(aPos, 1.0); }
"""
        private const val LINE_FS = """#version 300 es
precision mediump float;
uniform vec4 uColor;
out vec4 fragColor;
void main() { fragColor = uColor; }
"""
    }
}

data class CopySelection(val objectIndex: Int, val copy: Int, val dx: Float = 0f, val dy: Float = 0f)

data class ToolpathView(val gcode: GcodePreview, val firstLayer: Int, val lastLayer: Int, val showTravel: Boolean = false)

class BedLines private constructor(val points: FloatArray, val gridPoints: Int) {
    companion object {
        const val GRID_MM = 10f
        const val MAX_BED_MM = 5000f
        const val MAX_OUTLINE_POINTS = 1000

        fun of(bed: FloatArray, height: Float): BedLines {
            if (bed.size < 6 || bed.size / 2 > MAX_OUTLINE_POINTS) return BedLines(FloatArray(0), 0)
            if (bed.any { !it.isFinite() || kotlin.math.abs(it) > MAX_BED_MM }) return BedLines(FloatArray(0), 0)
            val out = ArrayList<Float>()
            fun line(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float) {
                out += x0; out += y0; out += z0; out += x1; out += y1; out += z1
            }
            var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
            for (i in bed.indices step 2) {
                minX = minOf(minX, bed[i]); maxX = maxOf(maxX, bed[i])
                minY = minOf(minY, bed[i + 1]); maxY = maxOf(maxY, bed[i + 1])
            }
            var x = ceil(minX / GRID_MM) * GRID_MM
            if (x <= minX) x += GRID_MM
            while (x < maxX) { line(x, minY, 0f, x, maxY, 0f); x += GRID_MM }
            var y = ceil(minY / GRID_MM) * GRID_MM
            if (y <= minY) y += GRID_MM
            while (y < maxY) { line(minX, y, 0f, maxX, y, 0f); y += GRID_MM }
            val grid = out.size / 3
            val n = bed.size / 2
            for (i in 0 until n) {
                val j = (i + 1) % n
                line(bed[2 * i], bed[2 * i + 1], 0f, bed[2 * j], bed[2 * j + 1], 0f)
                if (height > 0f) {
                    line(bed[2 * i], bed[2 * i + 1], height, bed[2 * j], bed[2 * j + 1], height)
                    line(bed[2 * i], bed[2 * i + 1], 0f, bed[2 * i], bed[2 * i + 1], height)
                }
            }
            return BedLines(out.toFloatArray(), grid)
        }
    }
}
