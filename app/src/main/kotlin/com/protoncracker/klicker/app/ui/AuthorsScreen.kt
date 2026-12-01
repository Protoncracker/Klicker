package com.protoncracker.klicker.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.protoncracker.klicker.BuildConfig
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.ui.theme.Dimens
import com.protoncracker.klicker.app.ui.theme.KlickerTelemetryStyles
import com.protoncracker.klicker.app.ui.theme.KlickerThemeTokens
import kotlinx.coroutines.delay

private const val URL_GITHUB_SPONSORS: String = "https://github.com/sponsors/protoncracker"
private const val URL_PATREON: String = "https://www.patreon.com/protoncracker"
private const val URL_KOFI: String = "https://ko-fi.com/protoncracker"
private const val URL_BMC: String = "https://www.buymeacoffee.com/protoncracker"
private const val URL_PAYPAL: String = "https://paypal.me/protoncracker"
private const val URL_MONERO: String = "https://protoncracker.com/monero"
private const val URL_DONATE_HUB: String = "https://protoncracker.com/donate"
private const val URL_WEBSITE: String = "https://protoncracker.com/"
private const val URL_GITHUB: String = "https://github.com/Protoncracker"
private const val URL_DISCORD: String = "https://discord.gg/wuYvh4cEUH"
private const val PIX_KEY_EMAIL: String = "protoncracker@duck.com"
private const val COMPACT_WIDTH_DP: Int = 380
private const val COMPACT_FONT_SCALE: Float = 1.15f
private const val COPIED_RESET_MS: Long = 2_000L

private enum class SupportGlyph {
    SponsorsHeart,
    Patreon,
    Kofi,
    Coffee,
    PayPal,
    Monero,
    Globe,
    Code,
    Chat,
}

/** Manifesto, direct creator support hub, community links, and GPLv3 open-source pledge. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
public fun AuthorsScreen(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scheme = MaterialTheme.colorScheme
    val colors = KlickerThemeTokens.colors
    val config = LocalConfiguration.current
    val fontScale = LocalDensity.current.fontScale
    val compactStack = config.screenWidthDp <= COMPACT_WIDTH_DP && fontScale >= COMPACT_FONT_SCALE

    var pixCopied by remember { mutableStateOf(false) }
    LaunchedEffect(pixCopied) {
        if (pixCopied) {
            delay(COPIED_RESET_MS)
            pixCopied = false
        }
    }

    val openExternalUrl: (String) -> Unit = { url ->
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    val shareMessage = stringResource(R.string.authors_share_text, URL_GITHUB)
    val shareChooserTitle = stringResource(R.string.authors_share_btn)
    val shareApp: () -> Unit = {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        runCatching {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, shareMessage)
            }
            context.startActivity(
                Intent.createChooser(send, shareChooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    val pixClipLabel = stringResource(R.string.authors_pix_title)
    val copyPixKey: () -> Unit = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(pixClipLabel, PIX_KEY_EMAIL))
            pixCopied = true
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Dimens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        // 1. Editorial Anti-Ad-Slop Hero Banner
        HeroManifestoCard()

        // 2. Direct Support Hub (Monthly + One-Time + Pix + Hub)
        SectionCard {
            SectionHeader(title = stringResource(R.string.authors_support_heading))
            Text(
                text = stringResource(R.string.authors_support_body),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
            )

            // Featured monthly backing
            Text(
                text = stringResource(R.string.authors_monthly_label),
                style = MaterialTheme.typography.labelLarge,
                color = scheme.primary,
                modifier = Modifier.semantics { heading() },
            )

            FeaturedSupportRow(
                glyph = SupportGlyph.SponsorsHeart,
                title = stringResource(R.string.authors_sponsors_title),
                subtitle = stringResource(R.string.authors_sponsors_desc),
                badgeText = stringResource(R.string.authors_featured_badge),
                highlighted = true,
                onClick = { openExternalUrl(URL_GITHUB_SPONSORS) },
            )

            FeaturedSupportRow(
                glyph = SupportGlyph.Patreon,
                title = stringResource(R.string.authors_patreon_title),
                subtitle = stringResource(R.string.authors_patreon_desc),
                badgeText = null,
                highlighted = false,
                onClick = { openExternalUrl(URL_PATREON) },
            )

            // One-time & privacy tips grid
            Text(
                text = stringResource(R.string.authors_onetime_label),
                style = MaterialTheme.typography.labelLarge,
                color = scheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(top = Dimens.SpaceXxs)
                    .semantics { heading() },
            )

            val oneTimeTiles = listOf(
                Triple(SupportGlyph.Kofi, R.string.authors_kofi_title, URL_KOFI),
                Triple(SupportGlyph.Coffee, R.string.authors_bmc_title, URL_BMC),
                Triple(SupportGlyph.PayPal, R.string.authors_paypal_title, URL_PAYPAL),
                Triple(SupportGlyph.Monero, R.string.authors_monero_title, URL_MONERO),
            )
            if (compactStack) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                ) {
                    oneTimeTiles.forEach { (glyph, labelRes, url) ->
                        CompactSupportTile(
                            glyph = glyph,
                            label = stringResource(labelRes),
                            onClick = { openExternalUrl(url) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                ) {
                    oneTimeTiles.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Max),
                            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                        ) {
                            pair.forEach { (glyph, labelRes, url) ->
                                CompactSupportTile(
                                    glyph = glyph,
                                    label = stringResource(labelRes),
                                    onClick = { openExternalUrl(url) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight(),
                                )
                            }
                        }
                    }
                }
            }

            // Instant Pix copy card (Brazil)
            val pixContainerColor by animateColorAsState(
                targetValue = if (pixCopied) colors.readyContainer else scheme.surfaceContainer,
                label = "pixCopiedBg",
            )
            val pixBorderColor by animateColorAsState(
                targetValue = if (pixCopied) colors.ready else scheme.outlineVariant,
                label = "pixCopiedBorder",
            )
            Surface(
                shape = Dimens.ShapeSm,
                color = pixContainerColor,
                border = BorderStroke(Dimens.StrokeThin, pixBorderColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = Dimens.SpaceXxs)
                    .defaultMinSize(minHeight = Dimens.MinTouchTarget)
                    .clip(Dimens.ShapeSm)
                    .clickable(role = Role.Button, onClick = copyPixKey),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.SpaceSm, vertical = Dimens.SpaceXs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.authors_pix_title),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (pixCopied) colors.onReadyContainer else scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = PIX_KEY_EMAIL,
                            style = KlickerTelemetryStyles.readout,
                            color = if (pixCopied) colors.onReadyContainer else scheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = if (pixCopied) colors.ready else scheme.primaryContainer,
                    ) {
                        Text(
                            text = stringResource(
                                if (pixCopied) R.string.authors_pix_copied else R.string.authors_pix_copy_btn,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (pixCopied) colors.onReady else scheme.onPrimaryContainer,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = Dimens.SpaceSm, vertical = Dimens.SpaceXxs),
                        )
                    }
                }
            }

            KlickerSecondaryButton(
                onClick = { openExternalUrl(URL_DONATE_HUB) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.authors_all_options_btn),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // 3. Creator & Community Spotlight
        SectionCard {
            SectionHeader(title = stringResource(R.string.authors_creator_heading))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
            ) {
                Surface(
                    shape = CircleShape,
                    color = scheme.surfaceContainerHigh,
                    border = BorderStroke(Dimens.StrokeMedium, scheme.primary),
                    modifier = Modifier.size(Dimens.LargeTouchTarget),
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_author_protoncracker),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.authors_creator_name),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.authors_creator_bio),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }

            val communityLinks = listOf(
                Triple(SupportGlyph.Globe, R.string.authors_btn_website, URL_WEBSITE),
                Triple(SupportGlyph.Code, R.string.authors_btn_github, URL_GITHUB),
                Triple(SupportGlyph.Chat, R.string.authors_btn_discord, URL_DISCORD),
            )
            if (compactStack) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                ) {
                    communityLinks.forEach { (glyph, labelRes, url) ->
                        CompactSupportTile(
                            glyph = glyph,
                            label = stringResource(labelRes),
                            onClick = { openExternalUrl(url) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                    verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                ) {
                    communityLinks.forEach { (glyph, labelRes, url) ->
                        CompactSupportTile(
                            glyph = glyph,
                            label = stringResource(labelRes),
                            onClick = { openExternalUrl(url) },
                        )
                    }
                }
            }
        }

        // 4. Zero-Cost Ways to Help
        SectionCard {
            SectionHeader(title = stringResource(R.string.authors_free_help_heading))
            Text(
                text = stringResource(R.string.authors_free_help_body),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
            )
            if (compactStack) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                ) {
                    KlickerPrimaryButton(
                        onClick = shareApp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.authors_share_btn),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    KlickerSecondaryButton(
                        onClick = { openExternalUrl(URL_GITHUB) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.authors_star_btn),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                ) {
                    KlickerPrimaryButton(
                        onClick = shareApp,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = stringResource(R.string.authors_share_btn),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    KlickerSecondaryButton(
                        onClick = { openExternalUrl(URL_GITHUB) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = stringResource(R.string.authors_star_btn),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // 5. Open-Source Parity & Version Footer
        Surface(
            shape = Dimens.ShapeSm,
            color = colors.readyContainer,
            border = BorderStroke(Dimens.StrokeThin, colors.ready),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Dimens.SpaceSm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
            ) {
                Text(
                    text = stringResource(R.string.authors_license_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onReadyContainer,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(R.string.authors_version_fmt, BuildConfig.VERSION_NAME),
                    style = KlickerTelemetryStyles.readout,
                    color = colors.onReadyContainer,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeroManifestoCard() {
    val scheme = MaterialTheme.colorScheme
    val colors = KlickerThemeTokens.colors
    Surface(
        shape = Dimens.ShapeMd,
        color = scheme.surfaceContainerHigh,
        border = BorderStroke(Dimens.StrokeThin, scheme.primary.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // Precision reticle watermark in the top-right corner
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .clip(Dimens.ShapeMd),
            ) {
                val accent = scheme.primary.copy(alpha = 0.14f)
                val faint = scheme.primary.copy(alpha = 0.07f)
                val center = Offset(size.width * 0.90f, size.height * 0.22f)
                val stroke = Stroke(width = 1.2.dp.toPx())
                drawCircle(faint, radius = 84.dp.toPx(), center = center, style = stroke)
                drawCircle(accent, radius = 52.dp.toPx(), center = center, style = stroke)
                drawCircle(accent, radius = 22.dp.toPx(), center = center, style = stroke)
                drawLine(faint, Offset(center.x - 96.dp.toPx(), center.y), Offset(center.x + 96.dp.toPx(), center.y), strokeWidth = 1.dp.toPx())
                drawLine(faint, Offset(center.x, center.y - 96.dp.toPx()), Offset(center.x, center.y + 96.dp.toPx()), strokeWidth = 1.dp.toPx())
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Dimens.SpaceMd),
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
            ) {
                Surface(
                    shape = CircleShape,
                    color = scheme.primaryContainer,
                    border = BorderStroke(Dimens.StrokeThin, scheme.primary.copy(alpha = 0.4f)),
                ) {
                    Text(
                        text = stringResource(R.string.authors_eyebrow),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = Dimens.SpaceSm, vertical = Dimens.SpaceXxs),
                    )
                }

                Text(
                    text = stringResource(R.string.authors_hero_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = scheme.onSurface,
                    modifier = Modifier.semantics { heading() },
                )

                Text(
                    text = stringResource(R.string.authors_hero_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                )

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                    verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                ) {
                    PledgePill(stringResource(R.string.authors_pledge_no_paywalls), colors.readyContainer, colors.onReadyContainer)
                    PledgePill(stringResource(R.string.authors_pledge_no_adslop), colors.readyContainer, colors.onReadyContainer)
                    PledgePill(stringResource(R.string.authors_pledge_open_source), scheme.secondaryContainer, scheme.onSecondaryContainer)
                }
            }
        }
    }
}

@Composable
private fun PledgePill(label: String, container: Color, content: Color) {
    Surface(
        shape = CircleShape,
        color = container,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = Dimens.SpaceSm, vertical = Dimens.SpaceXxs),
        )
    }
}

@Composable
private fun FeaturedSupportRow(
    glyph: SupportGlyph,
    title: String,
    subtitle: String,
    badgeText: String?,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = Dimens.ShapeSm,
        color = if (highlighted) scheme.primaryContainer else scheme.surfaceContainer,
        border = BorderStroke(
            width = if (highlighted) Dimens.StrokeMedium else Dimens.StrokeThin,
            color = if (highlighted) scheme.primary else scheme.outlineVariant,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = Dimens.LargeTouchTarget)
            .clip(Dimens.ShapeSm)
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.SpaceSm, vertical = Dimens.SpaceSm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
        ) {
            Surface(
                shape = Dimens.ShapeSm,
                color = if (highlighted) scheme.primary else scheme.surfaceContainerHigh,
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    SupportPlatformIcon(
                        glyph = glyph,
                        tint = if (highlighted) scheme.onPrimary else scheme.primary,
                        size = 20.dp,
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (highlighted) scheme.onPrimaryContainer else scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (badgeText != null) {
                        Surface(
                            shape = CircleShape,
                            color = scheme.primary,
                        ) {
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onPrimary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = Dimens.SpaceXs, vertical = 2.dp),
                            )
                        }
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (highlighted) scheme.onPrimaryContainer.copy(alpha = 0.85f) else scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "→",
                style = MaterialTheme.typography.titleMedium,
                color = if (highlighted) scheme.primary else scheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun CompactSupportTile(
    glyph: SupportGlyph,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = Dimens.ShapeSm,
        color = scheme.surfaceContainer,
        border = BorderStroke(Dimens.StrokeThin, scheme.outlineVariant),
        modifier = modifier
            .defaultMinSize(minHeight = Dimens.MinTouchTarget)
            .clip(Dimens.ShapeSm)
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Dimens.SpaceSm, vertical = Dimens.SpaceXs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
        ) {
            SupportPlatformIcon(glyph = glyph, tint = scheme.primary, size = 18.dp)
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = scheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SupportPlatformIcon(
    glyph: SupportGlyph,
    tint: Color,
    size: Dp,
) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w * 0.11f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (glyph) {
            SupportGlyph.SponsorsHeart -> {
                val p = Path().apply {
                    moveTo(w * 0.50f, h * 0.84f)
                    cubicTo(w * 0.12f, h * 0.58f, w * 0.10f, h * 0.24f, w * 0.32f, h * 0.20f)
                    cubicTo(w * 0.43f, h * 0.18f, w * 0.50f, h * 0.28f, w * 0.50f, h * 0.34f)
                    cubicTo(w * 0.50f, h * 0.28f, w * 0.57f, h * 0.18f, w * 0.68f, h * 0.20f)
                    cubicTo(w * 0.90f, h * 0.24f, w * 0.88f, h * 0.58f, w * 0.50f, h * 0.84f)
                    close()
                }
                drawPath(p, color = tint, style = stroke)
            }
            SupportGlyph.Patreon -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.16f, h * 0.16f),
                    size = Size(w * 0.16f, h * 0.68f),
                    cornerRadius = CornerRadius(w * 0.05f, w * 0.05f),
                )
                drawCircle(
                    color = tint,
                    radius = w * 0.24f,
                    center = Offset(w * 0.64f, h * 0.40f),
                )
            }
            SupportGlyph.Kofi, SupportGlyph.Coffee -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.16f, h * 0.36f),
                    size = Size(w * 0.52f, h * 0.44f),
                    cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
                    style = stroke,
                )
                drawArc(
                    color = tint,
                    startAngle = -90f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(w * 0.56f, h * 0.42f),
                    size = Size(w * 0.28f, h * 0.28f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.32f, h * 0.24f), Offset(w * 0.32f, h * 0.16f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.50f, h * 0.24f), Offset(w * 0.50f, h * 0.14f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            SupportGlyph.PayPal -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.14f, h * 0.24f),
                    size = Size(w * 0.72f, h * 0.52f),
                    cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.14f, h * 0.42f), Offset(w * 0.86f, h * 0.42f), strokeWidth = stroke.width)
            }
            SupportGlyph.Monero -> {
                drawCircle(color = tint, radius = w * 0.38f, style = stroke)
                val m = Path().apply {
                    moveTo(w * 0.26f, h * 0.66f)
                    lineTo(w * 0.26f, h * 0.34f)
                    lineTo(w * 0.50f, h * 0.56f)
                    lineTo(w * 0.74f, h * 0.34f)
                    lineTo(w * 0.74f, h * 0.66f)
                }
                drawPath(m, color = tint, style = stroke)
            }
            SupportGlyph.Globe -> {
                drawCircle(color = tint, radius = w * 0.38f, style = stroke)
                drawLine(tint, Offset(w * 0.12f, h * 0.50f), Offset(w * 0.88f, h * 0.50f), strokeWidth = stroke.width * 0.8f)
                drawOval(color = tint, topLeft = Offset(w * 0.32f, h * 0.12f), size = Size(w * 0.36f, h * 0.76f), style = Stroke(width = stroke.width * 0.8f))
            }
            SupportGlyph.Code -> {
                val left = Path().apply {
                    moveTo(w * 0.38f, h * 0.26f)
                    lineTo(w * 0.16f, h * 0.50f)
                    lineTo(w * 0.38f, h * 0.74f)
                }
                val right = Path().apply {
                    moveTo(w * 0.62f, h * 0.26f)
                    lineTo(w * 0.84f, h * 0.50f)
                    lineTo(w * 0.62f, h * 0.74f)
                }
                drawPath(left, color = tint, style = stroke)
                drawPath(right, color = tint, style = stroke)
            }
            SupportGlyph.Chat -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.14f, h * 0.18f),
                    size = Size(w * 0.72f, h * 0.52f),
                    cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
                    style = stroke,
                )
                val tail = Path().apply {
                    moveTo(w * 0.34f, h * 0.70f)
                    lineTo(w * 0.22f, h * 0.86f)
                    lineTo(w * 0.50f, h * 0.70f)
                }
                drawPath(tail, color = tint, style = stroke)
            }
        }
    }
}
