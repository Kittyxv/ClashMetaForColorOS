package com.github.kr328.clash.design.preference

import android.graphics.drawable.Drawable
import android.view.View
import android.widget.SeekBar
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.github.kr328.clash.common.compat.getDrawableCompat
import com.github.kr328.clash.design.databinding.PreferenceSliderBinding
import com.github.kr328.clash.design.util.layoutInflater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.reflect.KMutableProperty0

interface SliderPreference : Preference {
    var icon: Drawable?
    var title: CharSequence
    var summary: CharSequence?
    var value: Int
}

/** 带标题 / 说明的滑杆设置项（整数，按步长 1 取值） */
fun PreferenceScreen.slider(
    value: KMutableProperty0<Int>,
    range: IntRange,
    @StringRes title: Int,
    @DrawableRes icon: Int? = null,
    summaryFormatter: (Int) -> CharSequence? = { null },
    configure: SliderPreference.() -> Unit = {},
): SliderPreference {
    val binding = PreferenceSliderBinding.inflate(context.layoutInflater, root, false)

    val span = (range.last - range.first).coerceAtLeast(1)

    val impl = object : SliderPreference {
        override val view: View
            get() = binding.root

        override var icon: Drawable?
            get() = binding.iconView.background
            set(value) {
                binding.iconView.background = value
                binding.iconView.visibility = if (value == null) View.GONE else View.VISIBLE
            }

        override var title: CharSequence
            get() = binding.titleView.text
            set(value) {
                binding.titleView.text = value
            }

        override var summary: CharSequence?
            get() = binding.summaryView.text
            set(value) {
                binding.summaryView.text = value
                binding.summaryView.visibility = if (value == null) View.GONE else View.VISIBLE
            }

        override var value: Int = range.first
            set(v) {
                val clamped = v.coerceIn(range.first, range.last)

                field = clamped
                binding.sliderView.progress = clamped - range.first
                summary = summaryFormatter(clamped)
            }
    }

    binding.sliderView.max = span

    impl.icon = icon?.let { context.getDrawableCompat(it) }
    impl.title = context.getString(title)

    binding.sliderView.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
            val v = range.first + progress

            impl.value = v

            if (fromUser) {
                launch(Dispatchers.IO) {
                    value.set(v)
                }
            }
        }

        override fun onStartTrackingTouch(seekBar: SeekBar) {}

        override fun onStopTrackingTouch(seekBar: SeekBar) {}
    })

    launch(Dispatchers.Main) {
        val initial = withContext(Dispatchers.IO) {
            value.get()
        }.coerceIn(range.first, range.last)

        impl.value = initial
    }

    impl.configure()

    addElement(impl)

    return impl
}
