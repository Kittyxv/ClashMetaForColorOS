package com.github.kr328.clash.design.util

import android.content.Context
import android.content.res.ColorStateList
import androidx.appcompat.app.AlertDialog
import com.github.kr328.clash.design.databinding.DialogColorPickerBinding
import com.github.kr328.clash.design.theme.HomeTheme

/** 弹出自定义颜色选择框（HSV 取色），确定后回调所选 ARGB */
fun showColorPickerDialog(
    context: Context,
    title: CharSequence,
    initialColor: Int,
    onPicked: (Int) -> Unit,
) {
    val binding = DialogColorPickerBinding.inflate(context.layoutInflater)

    fun render(color: Int) {
        binding.colorPreview.backgroundTintList = ColorStateList.valueOf(color)
        binding.colorHex.text = HomeTheme.formatHex(color)
    }

    binding.colorPicker.setColor(initialColor)
    render(initialColor)
    binding.colorPicker.onColorChanged = { render(it) }

    AlertDialog.Builder(context)
        .setTitle(title)
        .setView(binding.root)
        .setPositiveButton(android.R.string.ok) { _, _ -> onPicked(binding.colorPicker.getColor()) }
        .setNegativeButton(android.R.string.cancel, null)
        .show()
}
