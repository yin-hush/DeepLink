package com.yinhush.fasts

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.core.net.toUri
import com.yinhush.fasts.data.SearchUrl
import com.yinhush.fasts.utils.AppPreferences

object UrlLauncher {

    private const val TAG = "UrlLauncher"

    /**
     * 无搜索词时直接打开目标 App 主活动（首页）
     */
    fun launchAppHome(context: Context, searchUrl: SearchUrl) {
        if (searchUrl.packageName.isNotBlank()) {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(searchUrl.packageName)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
                return
            }
            showError(context, "无法启动应用: ${searchUrl.name} (${searchUrl.packageName})")
            return
        }

        // 未配置包名时，退化为去掉 %s 的链接（网页会打开首页）
        val pattern = if (searchUrl.isUrl2Selected) searchUrl.urlPattern2 else searchUrl.urlPattern
        if (pattern.isNotBlank()) {
            launchSearchUrls(context, "", listOf(searchUrl))
        } else {
            showError(context, "未配置包名或链接: ${searchUrl.name}")
        }
    }

    fun launchSearchUrls(context: Context, searchQuery: String, selectedUrls: List<SearchUrl>) {
        if (selectedUrls.isEmpty()) {
            Toast.makeText(context, "请选择至少一个搜索链接", Toast.LENGTH_SHORT).show()
            return
        }

        val appPreferences = AppPreferences(context)
        val useBuiltInBrowser = appPreferences.getUseBuiltInBrowser()

        var launchCount = 0
        for (url in selectedUrls) {
            if (!url.isEnabled && selectedUrls.size > 1) continue

            try {
                val urlToUse = if (url.isUrl2Selected) url.urlPattern2 else url.urlPattern

                // 如果链接为空，尝试直接使用包名启动应用
                if (urlToUse.isEmpty()) {
                    if (url.packageName.isNotEmpty()) {
                        val launchIntent = context.packageManager.getLaunchIntentForPackage(url.packageName)
                        if (launchIntent != null) {
                            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(launchIntent)
                            launchCount++
                        } else {
                            showError(context, "无法启动应用: ${url.name} (${url.packageName})")
                        }
                    } else {
                        showError(context, "未配置URL或包名: ${url.name}")
                    }
                    continue
                }

                val formattedUrl = if (urlToUse.contains("%s")) {
                    if (searchQuery.isEmpty()) {
                        // 当搜索查询为空时，直接删除%s
                        urlToUse.replace("%s", "")
                    } else {
                        // 有搜索查询时，正常替换
                        urlToUse.replace("%s", Uri.encode(searchQuery))
                    }
                } else {
                    urlToUse
                }

                try {
                    // QQ音乐：用多个开源项目验证过的候选写法，选第一个能被系统解析的，
                    // 避免不同客户端版本对参数名/路径的差异导致“点了没反应”。
                    var effectiveUrl = formattedUrl
                    if (url.packageName == "com.tencent.qqmusic" && searchQuery.isNotBlank() &&
                        !isWebUrl(formattedUrl) && !url.isUrl2Selected) {
                        val q = Uri.encode(searchQuery)
                        val pJson = Uri.encode("{\"query\":\"$searchQuery\"}")
                        val candidates = listOf(
                            "qqmusic://qq.com/ui/search?key=$q",
                            "qqmusic://qq.com/ui/search?p=$pJson",
                            "qqmusic://qq.com/ui/search",
                            formattedUrl
                        )
                        effectiveUrl = candidates.firstOrNull { candidate ->
                            val testIntent = Intent(Intent.ACTION_VIEW, candidate.toUri())
                            testIntent.setPackage("com.tencent.qqmusic")
                            try {
                                testIntent.resolveActivity(context.packageManager) != null
                            } catch (e: Exception) {
                                false
                            }
                        } ?: formattedUrl
                        Log.d(TAG, "QQ音乐采用候选: $effectiveUrl")
                    }

                    val uri = effectiveUrl.toUri()
                    val isWeb = isWebUrl(effectiveUrl)

                    // 网页链接 + 内置浏览器：直接在 WebView 打开
                    if (useBuiltInBrowser && isWeb) {
                        openInBuiltInBrowser(context, url.copy(urlPattern = effectiveUrl))
                        launchCount++
                        continue
                    }

                    // 构造 intent，若目标应用已安装则指定包名
                    val intent = Intent(Intent.ACTION_VIEW, uri)
                    if (url.packageName.isNotEmpty() && isPackageInstalled(url.packageName, context.packageManager)) {
                        intent.setPackage(url.packageName)
                    }
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

                    // scheme 无法被任何 Activity 解析时降级到网页搜索，避免“点了没反应”
                    val resolvable = try {
                        intent.resolveActivity(context.packageManager) != null
                    } catch (e: Exception) {
                        false
                    }

                    if (!resolvable && !isWeb && url.urlPattern2.isNotBlank()) {
                        Log.w(TAG, "scheme 不可解析，降级网页: $formattedUrl")
                        val webFormatted = if (url.urlPattern2.contains("%s")) {
                            url.urlPattern2.replace("%s", Uri.encode(searchQuery))
                        } else {
                            url.urlPattern2
                        }
                        val webIntent = Intent(Intent.ACTION_VIEW, webFormatted.toUri())
                        webIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        try {
                            context.startActivity(webIntent)
                            launchCount++
                        } catch (we: Exception) {
                            showError(context, "无法打开链接: ${url.name}")
                        }
                        continue
                    }

                    context.startActivity(intent)
                    launchCount++
                } catch (e: Exception) {
                    Log.e(TAG, "URL格式错误或启动失败: $formattedUrl", e)
                    showError(context, "无法打开链接: ${url.name}")
                }
            } catch (e: Exception) {
                Log.e(TAG, "启动错误: ${url.name}", e)
                showError(context, "无法打开链接: ${url.name}")
            }
        }

        if (launchCount == 0 && selectedUrls.isNotEmpty()) {
            Toast.makeText(context, "没有成功启动任何链接，请检查配置", Toast.LENGTH_LONG).show()
        }
    }

    // 检查应用是否已安装
    private fun isPackageInstalled(packageName: String, packageManager: PackageManager): Boolean {
        return try {
            packageManager.getPackageInfo(packageName, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }

    private fun showError(context: Context, message: String) {
        Log.w(TAG, message)
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    // 检查是否是网页URL
    private fun isWebUrl(url: String): Boolean {
        return url.startsWith("http://", ignoreCase = true) ||
               url.startsWith("https://", ignoreCase = true)
    }

    // 检查是否是app intent URL (如 bilibili://, intent:// 等)
    private fun isAppIntentUrl(url: String): Boolean {
        return !url.startsWith("http://", ignoreCase = true) &&
               !url.startsWith("https://", ignoreCase = true)
    }

    // 在内置浏览器中打开URL
    private fun openInBuiltInBrowser(context: Context, searchUrl: SearchUrl) {
        if (context is MainActivity) {
            context.openInBuiltInBrowser(searchUrl)
        } else {
            // 如果context不是MainActivity，使用默认浏览器打开
            val intent = Intent(Intent.ACTION_VIEW, searchUrl.urlPattern.toUri())
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
