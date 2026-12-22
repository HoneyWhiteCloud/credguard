@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package com.credguard.app.ui.screens

import androidx.compose.ui.tooling.preview.Preview
import com.credguard.app.ui.theme.CredGuardTheme
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MergeType
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.credguard.app.R
import com.credguard.app.ui.CredGuardUiState
import com.credguard.app.ui.components.SectionCard
import com.credguard.app.ui.theme.TabularTextStyle

private const val GITHUB_REPO_URL = "https://github.com/HoneyWhiteCloud/credguard"
private const val GITHUB_RELEASES_URL = "$GITHUB_REPO_URL/releases"
private const val GITHUB_ISSUES_URL = "$GITHUB_REPO_URL/issues"
private const val GITHUB_ACTIONS_URL = "$GITHUB_REPO_URL/actions"
private const val GITHUB_CONTRIBUTORS_URL = "$GITHUB_REPO_URL/graphs/contributors"
private const val GITHUB_PULLS_URL = "$GITHUB_REPO_URL/pulls"
private const val GITHUB_MAINTAINER_URL = "https://github.com/HoneyWhiteCloud"
private const val AYA_RS_URL = "https://aya-rs.dev"

@Composable
fun ProjectAboutScreen(
    state: CredGuardUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onShowMessage: (String) -> Unit,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val noBrowserCopiedMsg = stringResource(R.string.msg_no_browser_copied)

    fun openExternalLink(label: String, url: String) {
        val opened = openInExternalBrowser(context, url)
        if (!opened) {
            onCopyText(label, url)
            onShowMessage(noBrowserCopiedMsg)
        }
    }

    val versionBadge = state.status.moduleVersion ?: stringResource(R.string.app_version_badge)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.project_about_title),
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        snackbarHost = { com.credguard.app.ui.components.CredGuardSnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Spacer(modifier = Modifier.height(4.dp)) }

            // Hero Brand Card
            item {
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        BrandShieldEmblem()
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = versionBadge,
                                style = MaterialTheme.typography.labelMedium.merge(TabularTextStyle),
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.project_tagline),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FeatureBadge(stringResource(R.string.project_badge_ebpf))
                            FeatureBadge(stringResource(R.string.project_badge_zero_net))
                            FeatureBadge(stringResource(R.string.project_badge_license))
                        }
                    }
                }
            }

            // GitHub Repository Links
            item {
                SectionCard(
                    title = stringResource(R.string.project_section_github_title),
                    subtitle = stringResource(R.string.project_section_github_subtitle),
                ) {
                    LinkRowItem(
                        icon = Icons.Rounded.Code,
                        title = stringResource(R.string.project_link_repo_title),
                        subtitle = "github.com/HoneyWhiteCloud/credguard",
                        onOpen = { openExternalLink("CredGuard GitHub", GITHUB_REPO_URL) },
                        onCopy = { onCopyText("CredGuard GitHub", GITHUB_REPO_URL) },
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    LinkRowItem(
                        icon = Icons.Rounded.NewReleases,
                        title = stringResource(R.string.project_link_releases_title),
                        subtitle = "github.com/HoneyWhiteCloud/credguard/releases",
                        onOpen = { openExternalLink("CredGuard Releases", GITHUB_RELEASES_URL) },
                        onCopy = { onCopyText("CredGuard Releases", GITHUB_RELEASES_URL) },
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    LinkRowItem(
                        icon = Icons.Rounded.BugReport,
                        title = stringResource(R.string.project_link_issues_title),
                        subtitle = "github.com/HoneyWhiteCloud/credguard/issues",
                        onOpen = { openExternalLink("CredGuard Issues", GITHUB_ISSUES_URL) },
                        onCopy = { onCopyText("CredGuard Issues", GITHUB_ISSUES_URL) },
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    LinkRowItem(
                        icon = Icons.Rounded.Verified,
                        title = stringResource(R.string.project_link_actions_title),
                        subtitle = "github.com/HoneyWhiteCloud/credguard/actions",
                        onOpen = { openExternalLink("CredGuard Actions", GITHUB_ACTIONS_URL) },
                        onCopy = { onCopyText("CredGuard Actions", GITHUB_ACTIONS_URL) },
                    )
                }
            }

            // Maintainers & Contributors
            item {
                SectionCard(
                    title = stringResource(R.string.project_section_contributors_title),
                    subtitle = stringResource(R.string.project_section_contributors_subtitle),
                ) {
                    val maintainerName = stringResource(R.string.project_maintainer_name)
                    val maintainerHandle = stringResource(R.string.project_maintainer_handle)
                    val shape = RoundedCornerShape(14.dp)
                    Surface(
                        shape = shape,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .clickable {
                                openExternalLink(maintainerName, GITHUB_MAINTAINER_URL)
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(44.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "HW",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = maintainerName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = maintainerHandle,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = stringResource(R.string.project_role_creator_maintainer),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = { onCopyText(maintainerName, GITHUB_MAINTAINER_URL) },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = stringResource(R.string.action_copy_link),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = stringResource(R.string.action_open_external),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    LinkRowItem(
                        icon = Icons.Rounded.Groups,
                        title = stringResource(R.string.project_contributors_all_title),
                        subtitle = stringResource(R.string.project_contributors_all_desc),
                        onOpen = { openExternalLink("CredGuard Contributors", GITHUB_CONTRIBUTORS_URL) },
                        onCopy = { onCopyText("CredGuard Contributors", GITHUB_CONTRIBUTORS_URL) },
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    LinkRowItem(
                        icon = Icons.AutoMirrored.Rounded.MergeType,
                        title = stringResource(R.string.project_pr_title),
                        subtitle = stringResource(R.string.project_pr_desc),
                        onOpen = { openExternalLink("CredGuard Pull Requests", GITHUB_PULLS_URL) },
                        onCopy = { onCopyText("CredGuard Pull Requests", GITHUB_PULLS_URL) },
                    )
                }
            }

            // Open-Source Ecosystem & Credits
            item {
                SectionCard(
                    title = stringResource(R.string.project_section_credits_title),
                    subtitle = stringResource(R.string.project_section_credits_subtitle),
                ) {
                    CreditItem(
                        title = stringResource(R.string.project_credit_aya_title),
                        description = stringResource(R.string.project_credit_aya_desc),
                        onClick = { openExternalLink("aya-rs", AYA_RS_URL) },
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                    CreditItem(
                        title = stringResource(R.string.project_credit_root_title),
                        description = stringResource(R.string.project_credit_root_desc),
                        onClick = null,
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                    CreditItem(
                        title = stringResource(R.string.project_credit_compose_title),
                        description = stringResource(R.string.project_credit_compose_desc),
                        onClick = null,
                    )
                }
            }

            // Zero-Network Privacy Pledge
            item {
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WifiOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(22.dp),
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.project_privacy_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.project_privacy_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun BrandShieldEmblem() {
    val isDark = isSystemInDarkTheme()
    val surfaceColor = if (isDark) Color(0xFF003B52) else Color(0xFF00506E)
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = surfaceColor,
        shadowElevation = 4.dp,
        modifier = Modifier.size(64.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.size(44.dp)) {
                val scale = size.minDimension / 56f
                val ox = (size.width - 56f * scale) / 2f
                val oy = (size.height - 56f * scale) / 2f
                fun sx(x: Float) = ox + (x - 26f) * scale
                fun sy(y: Float) = oy + (y - 26f) * scale

                val shieldPath = Path().apply {
                    moveTo(sx(54f), sy(30.5f))
                    lineTo(sx(36f), sy(38.4f))
                    lineTo(sx(36f), sy(52.1f))
                    cubicTo(
                        sx(36f), sy(64.2f),
                        sx(43.7f), sy(74.8f),
                        sx(54f), sy(77.9f),
                    )
                    cubicTo(
                        sx(64.3f), sy(74.8f),
                        sx(72f), sy(64.2f),
                        sx(72f), sy(52.1f),
                    )
                    lineTo(sx(72f), sy(38.4f))
                    close()
                }
                drawPath(path = shieldPath, color = Color.White)

                val checkPath = Path().apply {
                    moveTo(sx(45.5f), sy(53.8f))
                    lineTo(sx(50.8f), sy(59.1f))
                    lineTo(sx(62.8f), sy(46.8f))
                }
                drawPath(
                    path = checkPath,
                    color = surfaceColor,
                    style = Stroke(
                        width = 4.2f * scale,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
            }
        }
    }
}

@Composable
private fun FeatureBadge(text: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun LinkRowItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onOpen: () -> Unit,
    onCopy: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onOpen)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onCopy) {
            Icon(
                imageVector = Icons.Rounded.ContentCopy,
                contentDescription = stringResource(R.string.action_copy_link),
                modifier = Modifier.size(18.dp),
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
            contentDescription = stringResource(R.string.action_open_external),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun CreditItem(
    title: String,
    description: String,
    onClick: (() -> Unit)?,
) {
    val modifier = if (onClick != null) {
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp)
    } else {
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp)
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onClick != null) {
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = stringResource(R.string.action_open_external),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

private fun openInExternalBrowser(context: Context, url: String): Boolean {
    return runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}

// -------------------------------------------------------------------------------------------
// Previews
// -------------------------------------------------------------------------------------------

@Preview(showBackground = true, name = "Project About Screen Light")
@Composable
fun ProjectAboutScreenPreview() {
    CredGuardTheme(dynamicColor = false) {
        ProjectAboutScreen(
            state = CredGuardUiState(showSplash = false),
            snackbarHostState = SnackbarHostState(),
            onBack = {},
            onCopyText = { _, _ -> },
            onShowMessage = {},
        )
    }
}

