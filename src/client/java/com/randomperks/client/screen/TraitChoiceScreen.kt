package com.randomperks.client.screen

import com.randomperks.client.net.ClientPerkNetworking
import com.randomperks.network.PerkOptionData

/** 灰色特质选择，Esc 关闭时保留待选机会。 */
class TraitChoiceScreen(options: List<PerkOptionData>) : PerkGridScreen(
    "random-perks-bingo.screen.choose_trait",
    "random-perks-bingo.screen.choose_trait.hint",
    options,
    ClientPerkNetworking::pickTrait,
)
