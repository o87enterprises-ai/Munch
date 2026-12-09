package com.munch.core

import kotlin.math.abs
import kotlin.random.Random

/**
 * "Date Night Dash", the reward for a first confirmed date: a heart collects sparks in a maze while
 * red flags give chase. Cologne makes the flags back off for a while.
 */
class Game(private val random: Random = Random.Default) {
    enum class Dir(val dx: Int, val dy: Int) { UP(0, -1), DOWN(0, 1), LEFT(-1, 0), RIGHT(1, 0) }

    data class Cell(val x: Int, val y: Int) {
        fun step(dir: Dir) = Cell(x + dir.dx, y + dir.dy)
        fun distance(other: Cell) = abs(x - other.x) + abs(y - other.y)
    }

    class Flag(var cell: Cell, var dir: Dir)

    val width = MAZE[0].length
    val height = MAZE.size

    var player = start('P')
        private set
    var flags = newFlags()
        private set
    var sparks = cells('.')
        private set
    var colognes = cells('o')
        private set
    var lives = 3
        private set
    var score = 0
        private set
    var round = 1
        private set

    /** Ticks left during which flags can be cleared. */
    var charmed = 0
        private set

    var heading: Dir? = null
        private set
    private var wanted: Dir? = null
    private var ticks = 0

    val over get() = lives == 0

    fun isWall(cell: Cell) = MAZE.getOrNull(cell.y)?.getOrNull(cell.x).let { it == null || it == '#' }

    fun steer(dir: Dir) {
        wanted = dir
    }

    fun tick() {
        if (over) return
        ticks++
        wanted?.let { if (!isWall(player.step(it))) heading = it }
        val before = player
        heading?.let { if (!isWall(player.step(it))) player = player.step(it) }

        if (sparks.remove(player)) score += 10
        if (colognes.remove(player)) {
            score += 50
            charmed = 30
        } else if (charmed > 0) {
            charmed--
        }

        collide(before, emptyMap())
        // Flags rest every fourth tick (every other tick while charmed), so they can be outrun.
        if (ticks % (if (charmed > 0) 2 else 4) != 0) {
            val from = flags.associateWith { it.cell }
            flags.forEach(::move)
            collide(before, from)
        }

        if (sparks.isEmpty() && colognes.isEmpty()) {
            round++
            sparks = cells('.')
            colognes = cells('o')
            reset()
        }
    }

    private fun move(flag: Flag) {
        val open = Dir.entries.filter { !isWall(flag.cell.step(it)) }
        val back = Dir.entries.first { it.dx == -flag.dir.dx && it.dy == -flag.dir.dy }
        val choices = open.filter { it != back }.ifEmpty { open }
        flag.dir = when {
            random.nextInt(4) == 0 -> choices.random(random)
            charmed > 0 -> choices.maxBy { flag.cell.step(it).distance(player) }
            else -> choices.minBy { flag.cell.step(it).distance(player) }
        }
        flag.cell = flag.cell.step(flag.dir)
    }

    private fun collide(playerBefore: Cell, flagsFrom: Map<Flag, Cell>) {
        val hit = flags.filter { it.cell == player || (it.cell == playerBefore && flagsFrom[it] == player) }
        if (hit.isEmpty()) return
        if (charmed > 0) {
            hit.forEach {
                score += 200
                it.cell = start('F')
            }
        } else {
            lives--
            reset()
        }
    }

    private fun reset() {
        player = start('P')
        flags = newFlags()
        heading = null
        wanted = null
        charmed = 0
        ticks = 0
    }

    private fun newFlags() = listOf(Dir.LEFT, Dir.RIGHT, Dir.LEFT).take(2 + (round > 1).compareTo(false))
        .map { Flag(start('F'), it) }

    private fun cells(mark: Char): MutableSet<Cell> = MAZE.indices
        .flatMap { y -> MAZE[y].indices.filter { MAZE[y][it] == mark }.map { Cell(it, y) } }
        .toMutableSet()

    private fun start(mark: Char) = cells(mark).first()

    companion object {
        val MAZE = listOf(
            "#############",
            "#o....#....o#",
            "#.###.#.###.#",
            "#...........#",
            "##.#.###.#.##",
            "#..#..#..#..#",
            "#.###.#.###.#",
            "#.....F.....#",
            "#.###.#.###.#",
            "#..#.....#..#",
            "##.#.###.#.##",
            "#.....P.....#",
            "#.##.###.##.#",
            "#o.........o#",
            "#############",
        )
    }
}
