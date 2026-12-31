package com.github.kr328.clash.design.preference

import androidx.annotation.StringRes
import com.github.kr328.clash.design.databinding.PreferenceCategoryBinding
import com.github.kr328.clash.design.util.layoutInflater

/** 分类标题：留在卡片外面，之后的设置项进入新的一张分组卡片 */
fun PreferenceScreen.category(
    @StringRes text: Int,
) {
    val binding = PreferenceCategoryBinding
        .inflate(context.layoutInflater, root, false)

    binding.textView.text = context.getString(text)

    addStandalone(binding.root)
}
