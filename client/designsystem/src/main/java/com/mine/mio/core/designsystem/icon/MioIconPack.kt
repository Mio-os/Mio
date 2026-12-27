package com.mine.mio.core.designsystem.icon

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.vector.ImageVector

enum class MioIconKey {
    Back,
    Close,
    Check,
    MoreVertical,
    Add,
    Search,
    ChevronDown,
    Clear,
    Copy,
    Visibility,
    VisibilityOff,
    HomeTab,
    HomePets,
    HomeCreation,
    HomeSettings,
    ChatText,
}

@Immutable
interface MioIconPack {
    fun resolve(key: MioIconKey): ImageVector
}

object DefaultMioIconPack : MioIconPack {
    override fun resolve(key: MioIconKey): ImageVector = when (key) {
        MioIconKey.Back -> AppIcons.Back
        MioIconKey.Close -> AppIcons.Close
        MioIconKey.Check -> AppIcons.Settings_Check
        MioIconKey.MoreVertical -> AppIcons.More_Vertical
        MioIconKey.Add -> AppIcons.Add
        MioIconKey.Search -> AppIcons.Search
        // AppIcons has no dedicated downward chevron; callers rotate 90° (matching DrawerWorkspaceBar) or override via iconPack.
        MioIconKey.ChevronDown -> AppIcons.Chevron_Right
        // AppIcons.Clean is a broom icon for clearing logs; input clear buttons use Close.
        MioIconKey.Clear -> AppIcons.Close
        MioIconKey.Copy -> AppIcons.Chat_CopyOutline
        // AppIcons currently lacks dedicated eye/eye-off glyphs; temporary fallbacks until SVGs are added or overridden.
        MioIconKey.Visibility -> AppIcons.Settings_Render
        MioIconKey.VisibilityOff -> AppIcons.Close
        MioIconKey.HomeTab -> AppIcons.Home_Tab
        MioIconKey.HomePets -> AppIcons.Home_Pets
        MioIconKey.HomeCreation -> AppIcons.Home_Generation
        MioIconKey.HomeSettings -> AppIcons.Settings_Preference
        MioIconKey.ChatText -> AppIcons.Chat_Text
    }
}

val LocalMioIconPack = staticCompositionLocalOf<MioIconPack> { DefaultMioIconPack }
