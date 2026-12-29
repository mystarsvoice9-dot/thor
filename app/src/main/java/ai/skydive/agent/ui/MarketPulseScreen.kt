package ai.skydive.agent.ui

import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import ai.skydive.agent.brain.MarketPulseRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class MarketSection {
    NEWS,
    ETF_FLOWS
}

private enum class NewsFilter {
    ALL,
    CRYPTO,
    MARKETS
}

private enum class EtfAsset(val label: String, val url: String) {
    BITCOIN("Bitcoin", "https://farside.co.uk/bitcoin-etf-flow-all-data/"),
    ETHEREUM("Ethereum", "https://farside.co.uk/ethereum-etf-flow-all-data/")
}

@Composable
fun MarketPulseScreen(modifier: Modifier = Modifier) {
    var section by remember { mutableStateOf(MarketSection.NEWS) }
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SectionChip("Market news", section == MarketSection.NEWS) { section = MarketSection.NEWS }
            SectionChip("ETF flows", section == MarketSection.ETF_FLOWS) { section = MarketSection.ETF_FLOWS }
        }
        Spacer(Modifier.height(12.dp))
        when (section) {
            MarketSection.NEWS -> MarketNewsPanel(Modifier.weight(1f))
            MarketSection.ETF_FLOWS -> EtfFlowsPanel(Modifier.weight(1f))
        }
    }
}

@Composable
private fun MarketNewsPanel(modifier: Modifier = Modifier) {
    var refreshId by remember { mutableStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var snapshot by remember { mutableStateOf<MarketPulseRepository.Snapshot?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf(NewsFilter.ALL) }
    var refreshedAt by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(refreshId) {
        isLoading = true
        errorMessage = null
        try {
            val result = withContext(Dispatchers.IO) { MarketPulseRepository.load() }
            snapshot = result
            refreshedAt = System.currentTimeMillis()
            if (result.articles.isEmpty()) {
                errorMessage = "No headlines loaded. Check your connection and try again."
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            errorMessage = "Couldn't load market news. Check your connection and try again."
        } finally {
            isLoading = false
        }
    }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Market pulse", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    refreshedAt?.let { "Updated ${formatTime(it)}" } ?: "Live headlines from trusted publishers",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = {
                refreshId++
            }) {
                Text("Refresh")
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            NewsFilter.entries.forEach { option ->
                SectionChip(option.label(), filter == option) { filter = option }
            }
        }
        snapshot?.unavailableSources?.takeIf { it.isNotEmpty() }?.let { sources ->
            Text(
                "Unavailable: ${sources.joinToString()}",
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        errorMessage?.let { message ->
            Surface(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.errorContainer
            ) {
                Text(message, modifier = Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
        if (isLoading && snapshot == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            val visibleArticles = snapshot?.articles.orEmpty().filter { article ->
                when (filter) {
                    NewsFilter.ALL -> true
                    NewsFilter.CRYPTO -> article.category == MarketPulseRepository.Category.CRYPTO
                    NewsFilter.MARKETS -> article.category == MarketPulseRepository.Category.MARKETS
                }
            }
            androidx.compose.foundation.lazy.LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                items(visibleArticles.size) { index ->
                    val article = visibleArticles[index]
                    val context = LocalContext.current
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(article.url)))
                        },
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    article.source,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    formatTime(article.publishedAt),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                article.title,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EtfFlowsPanel(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var asset by remember { mutableStateOf(EtfAsset.BITCOIN) }
    var pageFailed by remember(asset) { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        Text("Crypto ETF flows", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            "Daily net flows in USD millions · positive = inflow · negative = outflow",
            modifier = Modifier.padding(top = 3.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            EtfAsset.entries.forEach { option ->
                SectionChip(option.label, asset == option) {
                    asset = option
                    pageFailed = false
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(asset.url)))
            }) {
                Text("Open source")
            }
        }
        Surface(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
        ) {
            if (pageFailed) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("ETF flow data couldn't be loaded.")
                    TextButton(onClick = {
                        pageFailed = false
                    }) { Text("Retry") }
                    TextButton(onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(asset.url)))
                    }) { Text("Open Farside Investors") }
                }
            } else {
                key(asset) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { viewContext ->
                            WebView(viewContext).apply {
                                settings.javaScriptEnabled = false
                                settings.domStorageEnabled = false
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView,
                                        request: WebResourceRequest
                                    ): Boolean {
                                        val uri = request.url
                                        val host = uri.host?.lowercase(Locale.ROOT)
                                        if (uri.scheme == "https" && host != null && host in FARSIDE_HOSTS) {
                                            return false
                                        }
                                        if (uri.scheme == "https") {
                                            viewContext.startActivity(Intent(Intent.ACTION_VIEW, uri))
                                        }
                                        return true
                                    }

                                    override fun onReceivedError(
                                        view: WebView,
                                        request: WebResourceRequest,
                                        error: android.webkit.WebResourceError
                                    ) {
                                        if (request.isForMainFrame) pageFailed = true
                                    }
                                }
                                loadUrl(asset.url)
                            }
                        },
                        update = { webView ->
                            if (webView.url != asset.url) webView.loadUrl(asset.url)
                        },
                        onRelease = WebView::destroy
                    )
                }
            }
        }
        Text(
            "Source: Farside Investors · Verify reported dates and revisions on the source page. Not investment advice.",
            modifier = Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SectionChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun NewsFilter.label(): String = when (this) {
    NewsFilter.ALL -> "All"
    NewsFilter.CRYPTO -> "Crypto"
    NewsFilter.MARKETS -> "Markets"
}

private fun formatTime(time: Long): String =
    SimpleDateFormat("MMM d · HH:mm", Locale.getDefault()).format(Date(time))

private val FARSIDE_HOSTS = setOf("farside.co.uk", "www.farside.co.uk")
