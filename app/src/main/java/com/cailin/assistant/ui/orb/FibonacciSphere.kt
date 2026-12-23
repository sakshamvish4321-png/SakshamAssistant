package com.cailin.assistant.ui.orb

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class Vec3(val x: Float, val y: Float, val z: Float)

/**
 * Generates evenly spaced points on a unit sphere using the Fibonacci lattice.
 */
object FibonacciSphere {
    private const val DEFAULT_COUNT = 700
    private val goldenAngle = PI * (3.0 - sqrt(5.0))

    fun generate(count: Int = DEFAULT_COUNT): List<Vec3> {
        val points = ArrayList<Vec3>(count)
        if (count <= 0) return points
        for (i in 0 until count) {
            val y = 1.0 - (i.toDouble() / (count - 1).coerceAtLeast(1)) * 2.0
            val radius = sqrt((1.0 - y * y).coerceAtLeast(0.0))
            val theta = goldenAngle * i
            val x = cos(theta) * radius
            val z = sin(theta) * radius
            points.add(Vec3(x.toFloat(), y.toFloat(), z.toFloat()))
        }
        return points
    }
}
