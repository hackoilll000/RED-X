package com.example.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.example.core.annotation.AnnotationEngine
import com.example.core.annotation.AnnotationInteractionMode
import com.example.core.annotation.AnnotationPanelState
import com.example.core.annotation.BrushStyle
import com.example.core.annotation.DrawingTool
import com.example.core.annotation.StrokeStyle
import com.example.core.annotation.TextAlignMode
import com.example.core.annotation.ToolGroup
import com.example.core.annotation.ToolPreset
import kotlin.math.abs

/**
 * Callbacks wiring the bottom-anchored Annotation Studio dock UI to AnnotationOverlayService.
 */
internal interface AnnotationDockListener {
    fun onChangePanelState(next: AnnotationPanelState)
    fun onSelectGroup(group: ToolGroup)
    fun onSelectTool(tool: DrawingTool)
    fun onSelectMode(mode: AnnotationInteractionMode)
    fun onSelectColor(color: Int)
    fun onToggleFavoriteColor(color: Int)
    fun onUpdateStyle(transform: (BrushStyle) -> BrushStyle)
    fun onUpdateEraserRadius(radiusPx: Float)
    fun onUndo()
    fun onRedo()
    fun onToggleLock()
    fun onToggleVisibility()
    fun onClearTap()
    fun onRestoreCleared()
    fun onTakeScreenshot()
    fun onApplyPreset(preset: ToolPreset)
    fun onSaveCurrentPreset()
    fun onClose()
}

internal data class AnnotationDockSnapshot(
    val panelState: AnnotationPanelState,
    val activeGroup: ToolGroup,
    val activeTool: DrawingTool,
    val mode: AnnotationInteractionMode,
    val style: BrushStyle,
    val eraserRadiusPx: Float,
    val canUndo: Boolean,
    val canRedo: Boolean,
    val canRestoreCleared: Boolean,
    val pendingClearConfirm: Boolean,
    val layerLocked: Boolean,
    val annotationsVisible: Boolean,
    val recentColors: List<Int>,
    val favoriteColors: List<Int>,
    val presets: List<ToolPreset>,
    val bottomInsetPx: Int,
    val sideInsetPx: Int,
)

/**
 * Minimalist, bottom-anchored Annotation Studio UI builder for WindowManager overlays.
 * Supports 3 clean states (Compact dock, Expanded studio, Full tool settings),
 * contextual tool properties, drag-to-expand/collapse handle, and adaptive phone/tablet widths.
 */
internal class AnnotationStudioDock(
    private val context: Context,
    private val listener: AnnotationDockListener,
    private val touchSlop: Int,
) {
    val root: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(COLOR_SURFACE)
            val r = dp(20f).toFloat()
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            setStroke(dp(1f), COLOR_BORDER)
        }
        elevation = dp(10f).toFloat()
    }

    private var lastPanelState: AnnotationPanelState? = null

    fun render(state: AnnotationDockSnapshot) {
        root.setPadding(
            dp(12f) + state.sideInsetPx,
            dp(6f),
            dp(12f) + state.sideInsetPx,
            dp(10f) + state.bottomInsetPx,
        )
        root.removeAllViews()
        lastPanelState = state.panelState

        root.addView(buildDragHandle(state.panelState))

        when (state.panelState) {
            AnnotationPanelState.COMPACT -> root.addView(buildCompactRow(state))
            AnnotationPanelState.EXPANDED -> {
                root.addView(buildTopRow(state))
                root.addView(buildGroupTabs(state))
                root.addView(buildToolRow(state))
                root.addView(divider())
                root.addView(buildContextualPropertyRow(state))
                root.addView(divider())
                root.addView(buildBottomActionRow(state))
            }
            AnnotationPanelState.FULL_SETTINGS -> {
                root.addView(buildTopRow(state))
                val scroll = ScrollView(context).apply {
                    isVerticalScrollBarEnabled = false
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(240f),
                    )
                }
                scroll.addView(buildFullSettingsContent(state))
                root.addView(scroll)
                root.addView(divider())
                root.addView(buildBottomActionRow(state))
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildDragHandle(panelState: AnnotationPanelState): View {
        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(4f), 0, dp(8f))
            contentDescription = "Drag up to expand or down to collapse Annotation Studio"
        }
        val pill = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(36f), dp(4f))
            background = GradientDrawable().apply {
                setColor(COLOR_MUTED)
                cornerRadius = dp(2f).toFloat()
            }
        }
        wrapper.addView(pill)

        var downY = 0f
        var handled = false
        wrapper.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = ev.rawY
                    handled = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!handled) {
                        val dy = ev.rawY - downY
                        if (abs(dy) > touchSlop * 2) {
                            handled = true
                            val next = if (dy < 0) {
                                when (panelState) {
                                    AnnotationPanelState.COMPACT -> AnnotationPanelState.EXPANDED
                                    AnnotationPanelState.EXPANDED -> AnnotationPanelState.FULL_SETTINGS
                                    AnnotationPanelState.FULL_SETTINGS -> AnnotationPanelState.FULL_SETTINGS
                                }
                            } else {
                                when (panelState) {
                                    AnnotationPanelState.FULL_SETTINGS -> AnnotationPanelState.EXPANDED
                                    AnnotationPanelState.EXPANDED -> AnnotationPanelState.COMPACT
                                    AnnotationPanelState.COMPACT -> AnnotationPanelState.COMPACT
                                }
                            }
                            if (next != panelState) listener.onChangePanelState(next)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!handled) {
                        val next = when (panelState) {
                            AnnotationPanelState.COMPACT -> AnnotationPanelState.EXPANDED
                            AnnotationPanelState.EXPANDED -> AnnotationPanelState.COMPACT
                            AnnotationPanelState.FULL_SETTINGS -> AnnotationPanelState.EXPANDED
                        }
                        listener.onChangePanelState(next)
                    }
                    true
                }
                else -> false
            }
        }
        return wrapper
    }

    private fun buildCompactRow(state: AnnotationDockSnapshot): View {
        val row = hRow(gravity = Gravity.CENTER_VERTICAL)
        val badge = chip(
            label = "${state.activeTool.label} • ${state.mode.label}",
            active = true,
            onClick = { listener.onChangePanelState(AnnotationPanelState.EXPANDED) },
        )
        row.addView(badge)

        row.addView(spacerWeight())

        val interactBtn = chip(
            label = if (state.mode == AnnotationInteractionMode.INTERACTION) "Draw" else "Interact",
            active = state.mode == AnnotationInteractionMode.INTERACTION,
            onClick = {
                val next = if (state.mode == AnnotationInteractionMode.INTERACTION) {
                    AnnotationInteractionMode.DRAWING
                } else {
                    AnnotationInteractionMode.INTERACTION
                }
                listener.onSelectMode(next)
            },
        )
        row.addView(interactBtn)
        row.addView(iconChip("↶", state.canUndo) { listener.onUndo() })
        row.addView(iconChip("↷", state.canRedo) { listener.onRedo() })
        row.addView(chip("Tools", active = false) { listener.onChangePanelState(AnnotationPanelState.EXPANDED) })
        row.addView(closeChip())
        return row
    }

    private fun buildTopRow(state: AnnotationDockSnapshot): View {
        val row = hRow(gravity = Gravity.CENTER_VERTICAL).apply {
            setPadding(0, 0, 0, dp(6f))
        }
        val title = TextView(context).apply {
            text = "${state.mode.label}  ·  ${state.activeTool.label}"
            setTextColor(COLOR_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        row.addView(title)
        row.addView(spacerWeight())
        row.addView(iconChip("↶", state.canUndo) { listener.onUndo() })
        row.addView(iconChip("↷", state.canRedo) { listener.onRedo() })
        row.addView(
            chip(
                label = if (state.layerLocked) "Locked" else "Lock",
                active = state.layerLocked,
                activeColor = COLOR_AMBER,
                onClick = { listener.onToggleLock() },
            ),
        )
        row.addView(closeChip())
        return row
    }

    private fun buildGroupTabs(state: AnnotationDockSnapshot): View {
        val scroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val row = hRow(gravity = Gravity.CENTER_VERTICAL).apply { setPadding(0, 0, 0, dp(4f)) }
        ToolGroup.entries.forEach { group ->
            val selected = group == state.activeGroup
            row.addView(
                TextView(context).apply {
                    text = group.label
                    setTextColor(if (selected) COLOR_TEXT else COLOR_SUBTEXT)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    typeface = Typeface.create(Typeface.SANS_SERIF, if (selected) Typeface.BOLD else Typeface.NORMAL)
                    setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
                    background = GradientDrawable().apply {
                        setColor(if (selected) COLOR_CHIP_ELEVATED else Color.TRANSPARENT)
                        cornerRadius = dp(8f).toFloat()
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = dp(4f) }
                    setOnClickListener { listener.onSelectGroup(group) }
                },
            )
        }
        scroll.addView(row)
        return scroll
    }

    private fun buildToolRow(state: AnnotationDockSnapshot): View {
        val scroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val row = hRow(gravity = Gravity.CENTER_VERTICAL).apply { setPadding(0, 0, 0, dp(4f)) }
        DrawingTool.entries.filter { it.group == state.activeGroup }.forEach { tool ->
            row.addView(
                chip(
                    label = tool.label,
                    active = tool == state.activeTool,
                    onClick = { listener.onSelectTool(tool) },
                ),
            )
        }
        scroll.addView(row)
        return scroll
    }

    private fun buildContextualPropertyRow(state: AnnotationDockSnapshot): View {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6f), 0, dp(6f))
        }

        // Color strip (hidden only for Eraser)
        if (state.activeTool != DrawingTool.ERASER) {
            val cScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
            val cRow = hRow(gravity = Gravity.CENTER_VERTICAL).apply { setPadding(0, 0, 0, dp(6f)) }
            val mergedColors = (state.favoriteColors + state.recentColors + AnnotationEngine.COLOR_PRESETS).distinct()
            mergedColors.forEach { col ->
                cRow.addView(colorDot(col, col == state.style.color))
            }
            cRow.addView(
                chip("HSV", active = false) {
                    listener.onChangePanelState(AnnotationPanelState.FULL_SETTINGS)
                },
            )
            cScroll.addView(cRow)
            container.addView(cScroll)
        }

        val propsScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val propsRow = hRow(gravity = Gravity.CENTER_VERTICAL)

        when {
            state.activeTool == DrawingTool.ERASER -> {
                propsRow.addView(labelTag("Eraser ${state.eraserRadiusPx.toInt()}px"))
                propsRow.addView(
                    compactSlider(
                        max = 90,
                        value = state.eraserRadiusPx.toInt().coerceIn(14, 90),
                        widthDp = 150f,
                    ) { v -> listener.onUpdateEraserRadius(v.coerceAtLeast(14).toFloat()) },
                )
            }
            state.activeTool.isTextTool -> {
                propsRow.addView(labelTag("${state.style.textSizeSp.toInt()}sp"))
                propsRow.addView(
                    compactSlider(
                        max = 42,
                        value = state.style.textSizeSp.toInt().coerceIn(12, 42),
                        widthDp = 96f,
                    ) { v -> listener.onUpdateStyle { it.copy(textSizeSp = v.coerceAtLeast(12).toFloat()) } },
                )
                TextAlignMode.entries.forEach { al ->
                    propsRow.addView(
                        chip(al.label, active = state.style.textAlign == al) {
                            listener.onUpdateStyle { it.copy(textAlign = al) }
                        },
                    )
                }
                propsRow.addView(
                    chip("BG", active = state.style.textBgEnabled) {
                        listener.onUpdateStyle { it.copy(textBgEnabled = !it.textBgEnabled) }
                    },
                )
                propsRow.addView(
                    chip("Outline", active = state.style.textOutlineEnabled) {
                        listener.onUpdateStyle { it.copy(textOutlineEnabled = !it.textOutlineEnabled) }
                    },
                )
            }
            state.activeTool.isFocusTool -> {
                propsRow.addView(labelTag("Size ${state.style.sizePx.toInt()}"))
                propsRow.addView(
                    compactSlider(
                        max = 36,
                        value = state.style.sizePx.toInt().coerceIn(4, 36),
                        widthDp = 140f,
                    ) { v -> listener.onUpdateStyle { it.copy(sizePx = v.coerceAtLeast(4).toFloat()) } },
                )
            }
            else -> {
                propsRow.addView(labelTag("Size ${state.style.sizePx.toInt()}"))
                propsRow.addView(
                    compactSlider(
                        max = 36,
                        value = state.style.sizePx.toInt().coerceIn(2, 36),
                        widthDp = 82f,
                    ) { v -> listener.onUpdateStyle { it.copy(sizePx = v.coerceAtLeast(2).toFloat()) } },
                )
                propsRow.addView(labelTag("${(state.style.opacity * 100).toInt()}%"))
                propsRow.addView(
                    compactSlider(
                        max = 100,
                        value = (state.style.opacity * 100).toInt().coerceIn(15, 100),
                        widthDp = 74f,
                    ) { v -> listener.onUpdateStyle { it.copy(opacity = v.coerceAtLeast(15) / 100f) } },
                )
                StrokeStyle.entries.forEach { st ->
                    propsRow.addView(
                        chip(st.label, active = state.style.strokeStyle == st) {
                            listener.onUpdateStyle { it.copy(strokeStyle = st) }
                        },
                    )
                }
                if (state.activeTool.isShape &&
                    state.activeTool != DrawingTool.LINE &&
                    state.activeTool != DrawingTool.ARROW &&
                    state.activeTool != DrawingTool.NUMBERED_MARKER
                ) {
                    propsRow.addView(
                        chip("Fill", active = state.style.shapeFilled) {
                            listener.onUpdateStyle { it.copy(shapeFilled = !it.shapeFilled) }
                        },
                    )
                }
            }
        }
        propsScroll.addView(propsRow)
        container.addView(propsScroll)
        return container
    }

    private fun buildBottomActionRow(state: AnnotationDockSnapshot): View {
        val scroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val row = hRow(gravity = Gravity.CENTER_VERTICAL).apply { setPadding(0, dp(6f), 0, 0) }
        row.addView(
            chip(
                label = if (state.mode == AnnotationInteractionMode.INTERACTION) "Interact ●" else "Interact",
                active = state.mode == AnnotationInteractionMode.INTERACTION,
                onClick = {
                    val next = if (state.mode == AnnotationInteractionMode.INTERACTION) {
                        AnnotationInteractionMode.DRAWING
                    } else {
                        AnnotationInteractionMode.INTERACTION
                    }
                    listener.onSelectMode(next)
                },
            ),
        )
        row.addView(
            chip(
                label = "Pointer",
                active = state.mode == AnnotationInteractionMode.POINTER,
                onClick = {
                    val next = if (state.mode == AnnotationInteractionMode.POINTER) {
                        AnnotationInteractionMode.DRAWING
                    } else {
                        AnnotationInteractionMode.POINTER
                    }
                    listener.onSelectMode(next)
                },
            ),
        )
        row.addView(chip("Shot", active = false) { listener.onTakeScreenshot() })
        row.addView(
            chip(
                label = if (state.annotationsVisible) "Hide" else "Show",
                active = !state.annotationsVisible,
                activeColor = COLOR_AMBER,
                onClick = { listener.onToggleVisibility() },
            ),
        )
        if (state.canRestoreCleared) {
            row.addView(chip("Restore", active = true, activeColor = COLOR_TEAL) { listener.onRestoreCleared() })
        } else {
            row.addView(
                chip(
                    label = if (state.pendingClearConfirm) "Confirm?" else "Clear",
                    active = state.pendingClearConfirm,
                    activeColor = COLOR_CRIMSON,
                    textColorOverride = COLOR_CRIMSON_TEXT,
                    onClick = { listener.onClearTap() },
                ),
            )
        }
        val inFull = state.panelState == AnnotationPanelState.FULL_SETTINGS
        row.addView(
            chip(
                label = if (inFull) "Studio" else "More",
                active = inFull,
                onClick = {
                    listener.onChangePanelState(
                        if (inFull) AnnotationPanelState.EXPANDED else AnnotationPanelState.FULL_SETTINGS,
                    )
                },
            ),
        )
        row.addView(
            chip(
                label = "Done",
                active = false,
                onClick = { listener.onChangePanelState(AnnotationPanelState.COMPACT) },
            ),
        )
        scroll.addView(row)
        return scroll
    }

    private fun buildFullSettingsContent(state: AnnotationDockSnapshot): View {
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4f), 0, dp(8f))
        }

        // RGB + HSV Live Color Picker
        val r = Color.red(state.style.color)
        val g = Color.green(state.style.color)
        val b = Color.blue(state.style.color)
        val hsv = FloatArray(3)
        Color.colorToHSV(state.style.color, hsv)
        val isFav = state.favoriteColors.contains(state.style.color)

        val swatchRow = hRow(gravity = Gravity.CENTER_VERTICAL).apply { setPadding(0, 0, 0, dp(6f)) }
        val swatch = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(28f), dp(28f)).apply { marginEnd = dp(8f) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(state.style.color)
                setStroke(dp(1.5f), Color.WHITE)
            }
        }
        val hexLabel = TextView(context).apply {
            text = String.format(
                java.util.Locale.US,
                "#%06X  HSV %.0f° %.0f%% %.0f%%",
                0xFFFFFF and state.style.color,
                hsv[0],
                hsv[1] * 100f,
                hsv[2] * 100f,
            )
            setTextColor(COLOR_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
        }
        swatchRow.addView(swatch)
        swatchRow.addView(hexLabel)
        swatchRow.addView(spacerWeight())
        swatchRow.addView(
            chip(if (isFav) "★ Saved" else "☆ Fav", active = isFav, activeColor = COLOR_AMBER) {
                listener.onToggleFavoriteColor(state.style.color)
            },
        )
        col.addView(swatchRow)

        col.addView(labeledSliderRow("R $r", 255, r) { nr -> listener.onSelectColor(Color.rgb(nr, g, b)) })
        col.addView(labeledSliderRow("G $g", 255, g) { ng -> listener.onSelectColor(Color.rgb(r, ng, b)) })
        col.addView(labeledSliderRow("B $b", 255, b) { nb -> listener.onSelectColor(Color.rgb(r, g, nb)) })
        col.addView(
            labeledSliderRow("Smooth ${(state.style.smoothing * 100).toInt()}%", 100, (state.style.smoothing * 100).toInt()) { v ->
                listener.onUpdateStyle { it.copy(smoothing = v / 100f) }
            },
        )

        // Presets section
        col.addView(sectionTitle("Presets"))
        val pScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val pRow = hRow(gravity = Gravity.CENTER_VERTICAL).apply { setPadding(0, dp(2f), 0, dp(6f)) }
        state.presets.forEach { preset ->
            pRow.addView(chip(preset.name, active = false) { listener.onApplyPreset(preset) })
        }
        pRow.addView(chip("+ Save", active = true) { listener.onSaveCurrentPreset() })
        pScroll.addView(pRow)
        col.addView(pScroll)

        // Recent + favorites strip
        if (state.favoriteColors.isNotEmpty() || state.recentColors.isNotEmpty()) {
            col.addView(sectionTitle("Favorites & Recent"))
            val fScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
            val fRow = hRow(gravity = Gravity.CENTER_VERTICAL).apply { setPadding(0, dp(2f), 0, dp(4f)) }
            (state.favoriteColors + state.recentColors).distinct().forEach { c ->
                fRow.addView(colorDot(c, c == state.style.color))
            }
            fScroll.addView(fRow)
            col.addView(fScroll)
        }

        // Layer notice
        col.addView(
            TextView(context).apply {
                text = "Collapsing keeps all strokes safe. Tap 'Interact' to touch apps underneath. On Android full-display capture, visible overlays are included in MP4."
                setTextColor(COLOR_SUBTEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                setPadding(0, dp(6f), 0, 0)
            },
        )
        return col
    }

    private fun labeledSliderRow(label: String, max: Int, value: Int, onChange: (Int) -> Unit): View {
        val row = hRow(gravity = Gravity.CENTER_VERTICAL).apply { setPadding(0, dp(1f), 0, dp(1f)) }
        val lbl = TextView(context).apply {
            text = label
            setTextColor(COLOR_SUBTEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.MONOSPACE
            layoutParams = LinearLayout.LayoutParams(dp(72f), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val sb = SeekBar(context).apply {
            this.max = max
            progress = value.coerceIn(0, max)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) onChange(progress)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        row.addView(lbl)
        row.addView(sb)
        return row
    }

    private fun compactSlider(max: Int, value: Int, widthDp: Float, onChange: (Int) -> Unit): SeekBar =
        SeekBar(context).apply {
            this.max = max
            progress = value.coerceIn(0, max)
            layoutParams = LinearLayout.LayoutParams(dp(widthDp), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6f)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) onChange(progress)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }

    private fun colorDot(color: Int, selected: Boolean): View = View(context).apply {
        val sz = dp(24f)
        layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = dp(7f) }
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setStroke(dp(if (selected) 2.5f else 1f), if (selected) COLOR_TEAL else COLOR_BORDER_STRONG)
        }
        setOnClickListener { listener.onSelectColor(color) }
    }

    private fun chip(
        label: String,
        active: Boolean,
        activeColor: Int = COLOR_TEAL,
        textColorOverride: Int? = null,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        text = label
        setTextColor(
            when {
                active && activeColor == COLOR_CRIMSON -> Color.WHITE
                active -> Color.parseColor("#08090B")
                textColorOverride != null -> textColorOverride
                else -> COLOR_TEXT
            },
        )
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = Typeface.create(Typeface.SANS_SERIF, if (active) Typeface.BOLD else Typeface.NORMAL)
        gravity = Gravity.CENTER
        minHeight = dp(32f)
        setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginEnd = dp(5f) }
        background = GradientDrawable().apply {
            setColor(if (active) activeColor else COLOR_CHIP)
            cornerRadius = dp(10f).toFloat()
            if (!active) setStroke(dp(1f), COLOR_BORDER)
        }
        setOnClickListener { onClick() }
    }

    private fun iconChip(symbol: String, enabled: Boolean, onClick: () -> Unit): TextView =
        chip(symbol, active = false) { if (enabled) onClick() }.apply {
            alpha = if (enabled) 1f else 0.35f
            isEnabled = enabled
        }

    private fun closeChip(): TextView = TextView(context).apply {
        text = "×"
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        gravity = Gravity.CENTER
        val sz = dp(30f)
        layoutParams = LinearLayout.LayoutParams(sz, sz)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(COLOR_CRIMSON)
        }
        contentDescription = "Close Annotation Studio"
        setOnClickListener { listener.onClose() }
    }

    private fun labelTag(text: String): TextView = TextView(context).apply {
        this.text = text
        setTextColor(COLOR_SUBTEXT)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        typeface = Typeface.MONOSPACE
        setPadding(dp(2f), 0, dp(2f), 0)
    }

    private fun sectionTitle(text: String): TextView = TextView(context).apply {
        this.text = text.uppercase()
        setTextColor(COLOR_SUBTEXT)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        setPadding(0, dp(6f), 0, dp(2f))
    }

    private fun divider(): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(1f),
        )
        setBackgroundColor(COLOR_BORDER)
    }

    private fun spacerWeight(): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
    }

    private fun hRow(gravity: Int = Gravity.START): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        this.gravity = gravity
    }

    private fun dp(value: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value,
        context.resources.displayMetrics,
    ).toInt()

    private companion object {
        const val COLOR_SURFACE = 0xF20D0F12.toInt()
        const val COLOR_CHIP = 0xFF1A1D23.toInt()
        const val COLOR_CHIP_ELEVATED = 0xFF252A33.toInt()
        const val COLOR_BORDER = 0xFF2A2F38.toInt()
        const val COLOR_BORDER_STRONG = 0xFF5A6270.toInt()
        const val COLOR_MUTED = 0xFF4B5260.toInt()
        const val COLOR_TEXT = 0xFFFAFAFB.toInt()
        const val COLOR_SUBTEXT = 0xFFA1A7B3.toInt()
        const val COLOR_TEAL = 0xFF6FE0D3.toInt()
        const val COLOR_AMBER = 0xFFEAB308.toInt()
        const val COLOR_CRIMSON = 0xFFFF3240.toInt()
        const val COLOR_CRIMSON_TEXT = 0xFFFF7A84.toInt()
    }
}
