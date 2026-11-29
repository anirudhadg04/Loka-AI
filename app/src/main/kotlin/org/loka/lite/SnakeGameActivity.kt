package org.loka.lite

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.loka.lite.speech.AssistantLanguage
import org.loka.lite.speech.SnakeGameCopy
import org.loka.lite.speech.SnakeGameStrings
import org.loka.lite.speech.UiStrings
import kotlin.math.abs
import kotlin.math.min

class SnakeGameActivity : Activity() {
    private lateinit var board: SnakeBoardView
    private lateinit var scoreValue: TextView
    private lateinit var bestValue: TextView
    private lateinit var gameButton: TextView
    private lateinit var gameCopy: SnakeGameCopy
    private var bestScore = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val preferences = getSharedPreferences("loka_preferences", MODE_PRIVATE)
        val language = AssistantLanguage.fromPreference(
            preferences.getString("assistant_language", null)
        )
        val copy = UiStrings.forLanguage(language)
        gameCopy = SnakeGameStrings.forLanguage(language)
        bestScore = preferences.getInt(BEST_SCORE_KEY, 0)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(22))
            background = getDrawable(R.drawable.loka_screen_background)
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(content)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "‹"
            textSize = 34f
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.loka_navy))
            contentDescription = "Back"
            isClickable = true
            isFocusable = true
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        val headerText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        headerText.addView(TextView(this).apply {
            text = "Snake"
            textSize = 24f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(getColor(R.color.loka_navy))
        })
        headerText.addView(TextView(this).apply {
            text = gameCopy.moveHint
            textSize = 12f
            setTextColor(getColor(R.color.loka_muted))
        })
        header.addView(headerText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(8)
        })
        content.addView(header, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(16)
        })

        val scoreRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val scoreCard = createStatCard(gameCopy.score).also { scoreValue = it.second }
        val bestCard = createStatCard(gameCopy.personalBest).also { bestValue = it.second }
        scoreRow.addView(scoreCard.first, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(6)
        })
        scoreRow.addView(bestCard.first, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(6)
        })
        content.addView(scoreRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(14)
        })
        scoreValue.text = "0"
        bestValue.text = bestScore.toString()

        val boardFrame = FrameLayout(this).apply {
            setBackgroundResource(R.drawable.conversation_card)
            clipToOutline = true
            clipChildren = true
        }
        board = SnakeBoardView(this, gameCopy).apply {
            onScoreChanged = ::updateScore
        }
        boardFrame.addView(board, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))
        content.addView(boardFrame, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(14)
        })

        content.addView(createDirectionPad(), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(14)
        })

        val gameActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        gameButton = gameButton(copy.play)
        val restartButton = gameButton(gameCopy.restart).apply {
            background = getDrawable(R.drawable.message_action_button)
            setTextColor(getColor(R.color.loka_teal_dark))
            setOnClickListener {
                board.startNewGame()
                updateGameButton()
            }
        }
        gameButton.setOnClickListener {
            if (board.isRunning) {
                board.pauseGame()
            } else {
                board.resumeGame()
            }
            updateGameButton()
        }
        gameActions.addView(gameButton, LinearLayout.LayoutParams(0, dp(52), 1f).apply {
            marginEnd = dp(6)
        })
        gameActions.addView(restartButton, LinearLayout.LayoutParams(0, dp(52), 1f).apply {
            marginStart = dp(6)
        })
        content.addView(gameActions, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        setContentView(scroll)
    }

    override fun onPause() {
        if (::board.isInitialized && board.isRunning) {
            board.pauseGame()
            updateGameButton()
        }
        super.onPause()
    }

    private fun createStatCard(label: String): Pair<LinearLayout, TextView> {
        val value = TextView(this).apply {
            textSize = 22f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(getColor(R.color.loka_navy))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setBackgroundResource(R.drawable.conversation_card)
            addView(TextView(this@SnakeGameActivity).apply {
                text = label
                textSize = 12f
                setTextColor(getColor(R.color.loka_muted))
            })
            addView(value)
        }
        return card to value
    }

    private fun createDirectionPad(): LinearLayout {
        val pad = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER }
        top.addView(directionButton("↑", "Move up") { board.moveUp() })
        val bottom = LinearLayout(this).apply { gravity = Gravity.CENTER }
        bottom.addView(directionButton("←", "Move left") { board.moveLeft() })
        bottom.addView(directionButton("↓", "Move down") { board.moveDown() })
        bottom.addView(directionButton("→", "Move right") { board.moveRight() })
        pad.addView(top)
        pad.addView(bottom)
        return pad
    }

    private fun directionButton(symbol: String, description: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = symbol
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.loka_navy))
            background = getDrawable(R.drawable.message_action_button)
            contentDescription = description
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(46)).apply {
                setMargins(dp(4), dp(3), dp(4), dp(3))
            }
        }

    private fun gameButton(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 15f
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(getColor(R.color.loka_navy))
        background = getDrawable(R.drawable.loka_pill_button)
        minHeight = dp(52)
        isClickable = true
        isFocusable = true
    }

    private fun updateScore(score: Int) {
        scoreValue.text = score.toString()
        if (score > bestScore) {
            bestScore = score
            bestValue.text = score.toString()
            getSharedPreferences("loka_preferences", MODE_PRIVATE)
                .edit()
                .putInt(BEST_SCORE_KEY, bestScore)
                .apply()
        }
    }

    private fun updateGameButton() {
        gameButton.text = when {
            board.isRunning -> gameCopy.pause
            board.isGameOver -> gameCopy.restart
            else -> UiStrings.forLanguage(
                AssistantLanguage.fromPreference(
                    getSharedPreferences("loka_preferences", MODE_PRIVATE)
                        .getString("assistant_language", null)
                )
            ).play
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val BEST_SCORE_KEY = "snake_personal_best"
    }
}

private enum class Direction {
    UP, DOWN, LEFT, RIGHT
}

private data class SnakeCell(val x: Int, val y: Int)

private class SnakeBoardView(
    context: android.content.Context,
    private val copy: SnakeGameCopy
) : View(context) {
    private val gridSize = 20
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var snake = mutableListOf<SnakeCell>()
    private var apple = SnakeCell(0, 0)
    private var direction = Direction.RIGHT
    private var queuedDirection = Direction.RIGHT
    private var downX = 0f
    private var downY = 0f
    private var score = 0
    var isRunning = false
        private set
    var isGameOver = false
        private set
    private var hasStarted = false
    var onScoreChanged: ((Int) -> Unit)? = null

    private val tick = object : Runnable {
        override fun run() {
            if (!isRunning) return
            advance()
            invalidate()
            onScoreChanged?.invoke(score)
            if (isRunning) handler.postDelayed(this, TICK_DELAY_MS)
        }
    }

    init {
        resetState()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthLimit = MeasureSpec.getSize(widthMeasureSpec).takeIf { it > 0 } ?: dp(340)
        val heightLimit = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            widthLimit
        } else {
            MeasureSpec.getSize(heightMeasureSpec)
        }
        val desired = min(min(widthLimit, heightLimit), dp(MAX_BOARD_SIZE_DP))
        setMeasuredDimension(
            resolveSize(desired, widthMeasureSpec),
            resolveSize(desired, heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val side = min(width, height).toFloat()
        if (side <= 0f) return
        paint.color = context.getColor(R.color.loka_surface)
        canvas.drawRect(0f, 0f, side, side, paint)

        val inset = dp(12).toFloat()
        val cell = (side - inset * 2f) / gridSize
        for (row in 0 until gridSize) {
            for (column in 0 until gridSize) {
                paint.color = if ((row + column) % 2 == 0) {
                    context.getColor(R.color.loka_surface)
                } else {
                    context.getColor(R.color.loka_surface_alt)
                }
                val left = inset + column * cell
                val top = inset + row * cell
                canvas.drawRoundRect(
                    RectF(left + 1f, top + 1f, left + cell - 1f, top + cell - 1f),
                    dp(4).toFloat(),
                    dp(4).toFloat(),
                    paint
                )
            }
        }

        paint.color = context.getColor(R.color.loka_recording)
        val appleCenterX = inset + (apple.x + 0.5f) * cell
        val appleCenterY = inset + (apple.y + 0.5f) * cell
        canvas.drawCircle(appleCenterX, appleCenterY, cell * 0.34f, paint)
        paint.color = context.getColor(R.color.loka_cyan)
        canvas.drawRoundRect(
            RectF(
                appleCenterX - cell * 0.04f,
                appleCenterY - cell * 0.50f,
                appleCenterX + cell * 0.04f,
                appleCenterY - cell * 0.28f
            ),
            cell * 0.05f,
            cell * 0.05f,
            paint
        )

        snake.forEachIndexed { index, segment ->
            paint.color = if (index == 0) {
                context.getColor(R.color.loka_teal_dark)
            } else {
                context.getColor(R.color.loka_teal)
            }
            val left = inset + segment.x * cell
            val top = inset + segment.y * cell
            canvas.drawRoundRect(
                RectF(left + cell * 0.08f, top + cell * 0.08f, left + cell * 0.92f, top + cell * 0.92f),
                cell * 0.25f,
                cell * 0.25f,
                paint
            )
        }

        if (!isRunning) {
            paint.color = 0xB5080B1B.toInt()
            canvas.drawRoundRect(
                RectF(inset, inset, side - inset, side - inset),
                dp(14).toFloat(),
                dp(14).toFloat(),
                paint
            )
            paint.color = context.getColor(R.color.loka_navy)
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = dp(20).toFloat()
            val message = when {
                isGameOver -> copy.gameOver
                hasStarted -> copy.pause
                else -> copy.tapToPlay
            }
            val maxTextWidth = side - inset * 2f
            if (paint.measureText(message) > maxTextWidth) {
                paint.textSize *= maxTextWidth / paint.measureText(message)
            }
            val baseline = side / 2f - (paint.ascent() + paint.descent()) / 2f
            canvas.drawText(message, side / 2f, baseline, paint)
            paint.textAlign = Paint.Align.LEFT
        }
    }

    fun startNewGame() {
        resetState()
        hasStarted = true
        startTicks()
    }

    fun resumeGame() {
        if (isGameOver) {
            startNewGame()
        } else {
            hasStarted = true
            startTicks()
        }
    }

    fun pauseGame() {
        isRunning = false
        handler.removeCallbacks(tick)
        invalidate()
    }

    fun moveUp() = changeDirection(Direction.UP)

    fun moveDown() = changeDirection(Direction.DOWN)

    fun moveLeft() = changeDirection(Direction.LEFT)

    fun moveRight() = changeDirection(Direction.RIGHT)

    private fun changeDirection(next: Direction) {
        if (next != opposite(direction)) queuedDirection = next
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (maxOf(abs(dx), abs(dy)) > dp(20)) {
                    val requestedDirection = if (abs(dx) > abs(dy)) {
                        if (dx > 0) Direction.RIGHT else Direction.LEFT
                    } else {
                        if (dy > 0) Direction.DOWN else Direction.UP
                    }
                    if (requestedDirection != opposite(direction)) {
                        queuedDirection = requestedDirection
                    }
                }
                return true
            }
        }
        return true
    }

    private fun startTicks() {
        isGameOver = false
        isRunning = true
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, TICK_DELAY_MS)
        invalidate()
    }

    private fun resetState() {
        handler.removeCallbacks(tick)
        snake = mutableListOf(
            SnakeCell(8, 10),
            SnakeCell(7, 10),
            SnakeCell(6, 10)
        )
        direction = Direction.RIGHT
        queuedDirection = direction
        score = 0
        isGameOver = false
        isRunning = false
        hasStarted = false
        placeApple()
        onScoreChanged?.invoke(score)
        invalidate()
    }

    private fun advance() {
        direction = queuedDirection
        val head = snake.first()
        val next = when (direction) {
            Direction.UP -> SnakeCell(head.x, head.y - 1)
            Direction.DOWN -> SnakeCell(head.x, head.y + 1)
            Direction.LEFT -> SnakeCell(head.x - 1, head.y)
            Direction.RIGHT -> SnakeCell(head.x + 1, head.y)
        }
        val eatsApple = next == apple
        val occupiedBody = snake.dropLast(if (eatsApple) 0 else 1)
        if (next.x !in 0 until gridSize || next.y !in 0 until gridSize || next in occupiedBody) {
            isRunning = false
            isGameOver = true
            handler.removeCallbacks(tick)
            invalidate()
            return
        }

        snake.add(0, next)
        if (eatsApple) {
            score += POINTS_PER_APPLE
            placeApple()
        } else {
            snake.removeAt(snake.lastIndex)
        }
    }

    private fun placeApple() {
        val emptyCells = buildList {
            for (y in 0 until gridSize) {
                for (x in 0 until gridSize) {
                    val cell = SnakeCell(x, y)
                    if (cell !in snake) add(cell)
                }
            }
        }
        apple = emptyCells.randomOrNull() ?: snake.first()
    }

    private fun opposite(value: Direction): Direction = when (value) {
        Direction.UP -> Direction.DOWN
        Direction.DOWN -> Direction.UP
        Direction.LEFT -> Direction.RIGHT
        Direction.RIGHT -> Direction.LEFT
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val TICK_DELAY_MS = 145L
        private const val POINTS_PER_APPLE = 10
        private const val MAX_BOARD_SIZE_DP = 480
    }
}
