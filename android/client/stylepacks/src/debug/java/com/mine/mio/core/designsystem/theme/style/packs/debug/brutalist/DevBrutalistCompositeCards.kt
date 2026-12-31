package com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.component.BrandIcon
import com.mine.mio.core.designsystem.component.BrandIconResolver
import com.mine.mio.core.designsystem.component.BrandIconType
import com.mine.mio.core.designsystem.component.EntityIconBackground
import com.mine.mio.core.designsystem.component.EntityIconSpec
import com.mine.mio.core.designsystem.component.EntityIconStyle
import com.mine.mio.core.designsystem.component.EntityImage
import com.mine.mio.core.designsystem.component.ScrollableSingleLineText
import com.mine.mio.core.designsystem.component.SwipeCardAction
import com.mine.mio.core.designsystem.component.entityAvatarStyle
import com.mine.mio.core.designsystem.component.looksLikeImageRef
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.motion.mioPressFeedback
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioIcons
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.colorSwatchSurface
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevBrutalistControlRenderer
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import kotlinx.coroutines.launch

private val BrutalistEntityCardPadH = 16.dp
private val BrutalistEntityCardPadV = 12.dp
private val BrutalistEntityCardGap = 14.dp
private val BrutalistEntityCardMoreSize = 36.dp
private val BrutalistEntityOptionAvatarSize = 32.dp
private val BrutalistEntitySelectSize = 36.dp
private val BrutalistEntitySelectIconSize = 18.dp
private val BrutalistEntitySelectStrokeWidth = 2.dp
private val BrutalistSettingsEntryMinHeight = 56.dp
private const val BrutalistFallbackLetterScale = 0.62f

@Composable
internal fun DevBrutalistEntityCardImpl(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier,
    titleModifier: Modifier,
    subtitle: String?,
    badge: String?,
    iconType: BrandIconType?,
    iconImage: String?,
    iconModifier: Modifier,
    leading: (@Composable () -> Unit)?,
    trailing: (@Composable () -> Unit)?,
    onMore: (() -> Unit)?,
    moreContentDescription: String?,
    selected: Boolean,
    @Suppress("UNUSED_PARAMETER") grouped: Boolean,
    @Suppress("UNUSED_PARAMETER") isFirst: Boolean,
    @Suppress("UNUSED_PARAMETER") isLast: Boolean,
    onLongClick: (() -> Unit)?,
    scrollableTitle: Boolean,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val engine = LocalSurfaceEngine.current
    val cardStyle = engine.surface(if (selected) SurfaceSlot.CardSelected else SurfaceSlot.Card, null)
    val contentColor = if (selected) {
        engine.selectedCardContentColor()
    } else {
        MaterialTheme.styleColors.colorScheme.onSurface
    }
    val clickModifier = if (onLongClick != null) {
        Modifier.combinedClickable(
            interactionSource = interactionSource,
            indication = LocalIndication.current,
            onClick = onClick,
            onLongClick = onLongClick,
        )
    } else {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = LocalIndication.current,
            onClick = onClick,
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .mioPressFeedback(interactionSource)
            .surface(cardStyle, RectangleShape, hazeState = null),
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(clickModifier)
                    .padding(horizontal = BrutalistEntityCardPadH, vertical = BrutalistEntityCardPadV),
                horizontalArrangement = Arrangement.spacedBy(BrutalistEntityCardGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (leading != null) {
                    leading.invoke()
                } else {
                    DevBrutalistEntityIconImpl(
                        name = title,
                        modifier = iconModifier,
                        image = iconImage,
                        type = iconType,
                        style = EntityIconStyle(),
                        contentDescription = null,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    if (scrollableTitle) {
                        ScrollableSingleLineText(
                            text = title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            modifier = titleModifier.fillMaxWidth(),
                        )
                    } else {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = titleModifier,
                        )
                    }
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (selected) contentColor else MaterialTheme.textColors.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (badge != null) {
                    DevBrutalistBadgeImpl(
                        text = badge,
                        modifier = Modifier,
                        pill = false,
                        banner = false,
                        actionLabel = null,
                        onAction = null,
                    )
                }
                trailing?.invoke()
                if (onMore != null) {
                    Box(
                        modifier = Modifier
                            .size(BrutalistEntityCardMoreSize)
                            .clickable(onClick = onMore),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = LocalMioIconPack.current.resolve(MioIconKey.MoreVertical),
                            contentDescription = moreContentDescription ?: stringResource(R.string.common_more),
                            modifier = Modifier.size(MaterialTheme.mioIcons.md),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun DevBrutalistEntityOptionRowImpl(
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    subtitle: String?,
    icon: EntityIconSpec?,
    subtitleMaxLines: Int,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = MaterialTheme.mioSpacing.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
    ) {
        if (icon != null) {
            DevBrutalistEntityIconImpl(icon.name, Modifier, icon.image, icon.type, icon.style, null)
        } else {
            DevBrutalistEntityIconImpl(name, Modifier, null, null, entityAvatarStyle(BrutalistEntityOptionAvatarSize), null)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.secondary,
                    maxLines = subtitleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        DevBrutalistControlRenderer.RadioButton(selected = selected, onClick = null)
    }
}

@Composable
internal fun DevBrutalistEntitySelectCircleImpl(
    selected: Boolean,
    unselectedIcon: ImageVector,
    contentDescription: String,
    onSelect: () -> Unit,
    modifier: Modifier,
    loading: Boolean,
    enabled: Boolean,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val engine = LocalSurfaceEngine.current
    val selectSurface = engine.surface(
        if (selected) SurfaceSlot.CardSelected else SurfaceSlot.ControlInset,
        null,
    )
    val selectedContent = engine.selectedCardContentColor()

    Box(
        modifier = modifier
            .size(BrutalistEntitySelectSize)
            .surface(selectSurface, RectangleShape, hazeState = null)
            .selectable(
                selected = selected,
                enabled = enabled && !loading,
                role = Role.RadioButton,
                onClick = onSelect,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        when {
            loading -> DevBrutalistControlRenderer.CircularProgressIndicator(
                modifier = Modifier.size(BrutalistEntitySelectIconSize),
                strokeWidth = BrutalistEntitySelectStrokeWidth,
                color = if (selected) selectedContent else scheme.primary,
            )
            selected -> Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                contentDescription = null,
                tint = selectedContent,
                modifier = Modifier.size(BrutalistEntitySelectIconSize),
            )
            else -> Icon(
                imageVector = unselectedIcon,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(BrutalistEntitySelectIconSize),
            )
        }
    }
}

@Composable
internal fun DevBrutalistEntityIconImpl(
    name: String,
    modifier: Modifier,
    image: String?,
    type: BrandIconType?,
    style: EntityIconStyle,
    contentDescription: String?,
) {
    val context = LocalContext.current
    val darkTheme = LocalDarkMode.current
    val imageRef = image?.takeIf { it.looksLikeImageRef() }
    val brandType = remember(type, name, imageRef, darkTheme) {
        if (imageRef != null) {
            null
        } else {
            type?.takeIf { t -> BrandIconResolver.resolve(context, t, name, darkTheme) != null }
        }
    }
    val resolvedSize = if (style.size == Dp.Unspecified) MaterialTheme.mioBaselines.avatarCompactSize else style.size
    val resolvedContentSize = if (style.contentSize == Dp.Unspecified) MaterialTheme.mioIcons.lg else style.contentSize
    val surfaceStyle = when (val bg = style.background) {
        EntityIconBackground.None -> null
        EntityIconBackground.SurfaceBright -> LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null)
        is EntityIconBackground.Custom -> colorSwatchSurface(bg.color)
    }
    val surfaceMod = if (surfaceStyle != null) Modifier.surface(surfaceStyle, RectangleShape, hazeState = null) else Modifier

    Box(
        modifier = modifier
            .size(resolvedSize)
            .then(surfaceMod),
        contentAlignment = Alignment.Center,
    ) {
        when {
            imageRef != null -> EntityImage(
                model = imageRef,
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(),
            )
            brandType != null -> BrandIcon(
                name = name,
                type = brandType,
                contentDescription = contentDescription,
                modifier = Modifier.size(resolvedContentSize),
            )
            else -> Text(
                text = type?.let { BrandIconResolver.fallbackLetter(it, name) }
                    ?: name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString().orEmpty(),
                style = style.fallbackTextStyle ?: MaterialTheme.typography.titleMedium.copy(
                    fontSize = with(LocalDensity.current) { (resolvedSize * BrutalistFallbackLetterScale).toSp() },
                    lineHeight = TextUnit.Unspecified,
                    fontWeight = FontWeight.Bold,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                ),
                color = style.fallbackColor ?: MaterialTheme.styleColors.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
internal fun DevBrutalistSettingsEntryItemImpl(
    icon: ImageVector,
    headline: String,
    supporting: String,
    modifier: Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = BrutalistSettingsEntryMinHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(MaterialTheme.mioIcons.md),
            tint = MaterialTheme.styleColors.colorScheme.primary,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = headline,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
            )
            Text(
                text = supporting,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevBrutalistSwipeDeleteCardImpl(
    onDelete: () -> Unit,
    modifier: Modifier,
    secondaryAction: SwipeCardAction?,
    deleteContentDescription: String?,
    cancelContentDescription: String?,
    content: @Composable () -> Unit,
) {
    val resolvedDeleteDesc = deleteContentDescription ?: stringResource(R.string.swipe_delete)
    val resolvedCancelDesc = cancelContentDescription ?: stringResource(R.string.swipe_cancel)
    val swipeState = rememberSwipeToDismissBoxState()
    val scope = rememberCoroutineScope()
    val instantReset = LocalReducedMotion.current || MaterialTheme.mioMotion.paradigm == MotionParadigm.Instant
    val scheme = MaterialTheme.styleColors.colorScheme
    val resetSwipe: () -> Unit = {
        scope.launch {
            if (instantReset) swipeState.snapTo(SwipeToDismissBoxValue.Settled) else swipeState.reset()
        }
    }

    DevBrutalistControlRenderer.SwipeToDismissBox(
        state = swipeState,
        backgroundContent = {
            val iconPack = LocalMioIconPack.current
            Row(
                modifier = Modifier.fillMaxSize().padding(MaterialTheme.mioSpacing.s),
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DevBrutalistControlRenderer.IconButton(onClick = resetSwipe) {
                    Icon(iconPack.resolve(MioIconKey.Close), contentDescription = resolvedCancelDesc)
                }
                if (secondaryAction != null) {
                    DevBrutalistControlRenderer.FilledIconButton(
                        onClick = {
                            secondaryAction.onClick()
                            resetSwipe()
                        },
                        active = true,
                        shape = RectangleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = scheme.secondaryContainer,
                            contentColor = scheme.onSecondaryContainer,
                        ),
                        modifier = Modifier.size(BrutalistEntityCardMoreSize),
                    ) {
                        Icon(
                            imageVector = iconPack.resolve(secondaryAction.iconKey),
                            contentDescription = secondaryAction.contentDescription,
                        )
                    }
                }
                DevBrutalistControlRenderer.FilledIconButton(
                    onClick = {
                        onDelete()
                        resetSwipe()
                    },
                    active = true,
                    shape = RectangleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = scheme.error,
                        contentColor = scheme.onError,
                    ),
                    modifier = Modifier.size(BrutalistEntityCardMoreSize),
                ) {
                    Icon(iconPack.resolve(MioIconKey.Delete), contentDescription = resolvedDeleteDesc)
                }
            }
        },
        enableDismissFromStartToEnd = false,
        modifier = modifier,
    ) {
        content()
    }
}
