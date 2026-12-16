package com.randomperks.client.screen

import com.randomperks.network.PerkOptionData

/** 净化和升华共用已拥有词条选择器，Esc 关闭时保留使用次数。 */
class OwnedPerkPickScreen(
    titleKey: String,
    hintKey: String,
    options: List<PerkOptionData>,
    onPick: (String) -> Unit,
) : PerkGridScreen(titleKey, hintKey, options, onPick)
