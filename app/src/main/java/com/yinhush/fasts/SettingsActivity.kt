package com.yinhush.fasts

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import com.yinhush.fasts.preferences.WallpaperPreference
import com.yinhush.fasts.utils.SearchHistoryManager
import androidx.fragment.app.viewModels
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import com.yinhush.fasts.utils.UiUtils
import com.yalantis.ucrop.UCrop
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.content.ContentResolver
import android.content.Context
import android.graphics.Color
import android.util.Base64
import java.lang.Throwable
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONArray
import com.yinhush.fasts.BuildConfig
import com.yinhush.fasts.data.PresetGroup
import com.yinhush.fasts.data.SearchUrl

class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val toolbar: androidx.appcompat.widget.Toolbar = findViewById(R.id.toolbar)
        setSupportActionBar(toolbar)

        // 应用顶栏颜色
        UiUtils.applyToolbarColor(this)

        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        title = "设置"

        // 仅在首次创建时添加 Fragment
        if (savedInstanceState == null) {
            supportFragmentManager
                .beginTransaction()
                .replace(R.id.settings_container, SettingsFragment()) // 使用布局中的容器
                .commit()
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onResume() {
        super.onResume()
        // 每次恢复时重新应用顶栏颜色，确保与主界面保持一致
        UiUtils.applyToolbarColor(this)
    }

    class SettingsFragment : PreferenceFragmentCompat() {

        private lateinit var searchHistoryManager: SearchHistoryManager

        private val searchViewModel: SearchViewModel by viewModels {
            SearchViewModelFactory((requireActivity().application as SearchApplication).repository)
        }

        private val createBackupFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
            uri?.let { exportBackup(it) }
        }

        private val openRestoreFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            uri?.let { importBackup(it) }
        }

        private var currentPhotoUri: Uri? = null
        private var selectingDarkWallpaper: Boolean = false // Moved here for broader access if needed

        private lateinit var wallpaperActivityResultLauncher: ActivityResultLauncher<Intent>
        private lateinit var cameraActivityResultLauncher: ActivityResultLauncher<Intent>
        private lateinit var ucropActivityResultLauncher: ActivityResultLauncher<Intent> // For UCrop result

        // 添加相机权限请求
        private val requestCameraPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted ->
            if (isGranted) {
                // 权限被授予，可以打开相机
                launchCamera()
            } else {
                // 权限被拒绝
                Toast.makeText(requireContext(), "需要相机权限才能拍摄照片", Toast.LENGTH_SHORT).show()
            }
        }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.preferences, rootKey)
            searchHistoryManager = SearchHistoryManager(requireContext())

            // DeepSeek 设置
            setupDeepSeekPreferences()

            // 内置浏览器开关
            val builtInBrowserSwitch = findPreference<SwitchPreferenceCompat>("pref_use_built_in_browser")
            val appPreferences = com.yinhush.fasts.utils.AppPreferences(requireContext())
            builtInBrowserSwitch?.apply {
                isChecked = appPreferences.getUseBuiltInBrowser()
                setOnPreferenceChangeListener { _, newValue ->
                    val enabled = newValue as Boolean
                    appPreferences.setUseBuiltInBrowser(enabled)
                    true
                }
            }

            // 搜索历史开关
            val historySwitch = findPreference<SwitchPreferenceCompat>("pref_history")
            historySwitch?.apply {
                isChecked = searchHistoryManager.isHistoryEnabled()
                setOnPreferenceChangeListener { _, newValue ->
                    val enabled = newValue as Boolean
                    searchHistoryManager.setHistoryEnabled(enabled)
                    true
                }
            }

            // 备份与恢复
            findPreference<Preference>("pref_backup")?.setOnPreferenceClickListener {
                createBackupFile.launch("deeplink_backup.json")
                true
            }
            findPreference<Preference>("pref_restore")?.setOnPreferenceClickListener {
                openRestoreFile.launch(arrayOf("application/json"))
                true
            }

            // GitHub 预设链接导入
            findPreference<Preference>("pref_import_presets")?.setOnPreferenceClickListener {
                loadPresetFromGithub()
                true
            }
            searchViewModel.presetImportResult.observe(this) { count ->
                if (count > 0) {
                    Toast.makeText(requireContext(), "已导入 $count 个预设链接", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(requireContext(), "没有新增链接（可能已存在）", Toast.LENGTH_SHORT).show()
                }
            }

            // 顶栏颜色修改: ListPreference
            val colorPref = findPreference<ListPreference>("pref_toolbar_color")
            colorPref?.setOnPreferenceChangeListener { _, newValue ->
                // 保存到 SharedPreferences
                val colorValue = newValue as String
                requireContext().getSharedPreferences("ui_prefs", 0).edit { putString("toolbar_color", colorValue) }
                activity?.recreate()
                true
            }

            // 壁纸（浅色、深色）
            val lightWallpaperPref = findPreference<WallpaperPreference>("pref_wallpaper_light")
            val darkWallpaperPref = findPreference<WallpaperPreference>("pref_wallpaper_dark")

            lightWallpaperPref?.setOnDeleteClickListener {
                clearWallpaper(false)
            }

            darkWallpaperPref?.setOnDeleteClickListener {
                clearWallpaper(true)
            }

            wallpaperActivityResultLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                if (result.resultCode == RESULT_OK) { // Changed from Activity.RESULT_OK
                    result.data?.data?.let { uri ->
                        startCrop(uri) // Launch UCrop
                    }
                }
            }

            cameraActivityResultLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                if (result.resultCode == RESULT_OK) { // Changed from Activity.RESULT_OK
                    currentPhotoUri?.let { uri ->
                        startCrop(uri) // Launch UCrop
                    }
                }
            }

            ucropActivityResultLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                if (result.resultCode == RESULT_OK) {
                    val resultUri = result.data?.let { intent -> UCrop.getOutput(intent) as? Uri }
                    if (resultUri != null) {
                        try {
                            saveWallpaperUri(resultUri)
                        } catch (_: ClassCastException) {
                            Toast.makeText(requireContext(), "剪裁结果类型错误", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        Toast.makeText(requireContext(), "剪裁失败", Toast.LENGTH_SHORT).show()
                    }
                } else if (result.resultCode == UCrop.RESULT_ERROR) {
                    val cropError = result.data?.let { intent -> UCrop.getError(intent) as? Throwable }
                    val errorMessage = cropError?.message ?: "未知剪裁错误"
                    Toast.makeText(requireContext(), "剪裁错误: $errorMessage", Toast.LENGTH_SHORT).show()
                }
            }

            // 版本显示
            findPreference<Preference>("pref_version")?.summary = "v" + BuildConfig.VERSION_NAME

            // 检查更新
            findPreference<Preference>("pref_check_update")?.setOnPreferenceClickListener {
                checkLatestVersion()
                true
            }

            lightWallpaperPref?.setOnPreferenceClickListener {
                selectingDarkWallpaper = false
                showWallpaperSourceDialog()
                true
            }

            darkWallpaperPref?.setOnPreferenceClickListener {
                selectingDarkWallpaper = true
                showWallpaperSourceDialog()
                true
            }
        }

        private fun showWallpaperSourceDialog() {
            val options = arrayOf("图库", "文件管理器", "拍摄")
            AlertDialog.Builder(requireContext())
                .setTitle("选择壁纸来源")
                .setItems(options) { _, which ->
                    when (which) {
                        0 -> openGallery()
                        1 -> openFileManager()
                        2 -> openCamera()
                    }
                }
                .show()
        }

        private fun openGallery() {
            val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            wallpaperActivityResultLauncher.launch(intent)
        }

        private fun openFileManager() {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            intent.addCategory(Intent.CATEGORY_OPENABLE)
            intent.type = "image/*"
            wallpaperActivityResultLauncher.launch(intent)
        }

        private fun openCamera() {
            // 请求相机权限
            requestCameraPermissionLauncher.launch(android.Manifest.permission.CAMERA)
        }

        private fun launchCamera() {
            Intent(MediaStore.ACTION_IMAGE_CAPTURE).also { takePictureIntent ->
                takePictureIntent.resolveActivity(requireActivity().packageManager)?.also {
                    val photoFile: File? = try {
                        createImageFile()
                    } catch (_: IOException) { // Changed ex to _
                        Toast.makeText(requireContext(), "失败", Toast.LENGTH_SHORT).show()
                        null
                    }
                    photoFile?.also {
                        val photoURI: Uri = FileProvider.getUriForFile(
                            requireContext(),
                            "${BuildConfig.APPLICATION_ID}.provider",
                            it
                        )
                        currentPhotoUri = photoURI
                        takePictureIntent.putExtra(MediaStore.EXTRA_OUTPUT, photoURI)
                        cameraActivityResultLauncher.launch(takePictureIntent)
                    }
                }
            }
        }

        private fun startCrop(sourceUri: Uri) {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val destinationFileName = "cropped_wallpaper_${timestamp}.jpg"
            // Using cacheDir for the cropped image destination
            val destinationUri = Uri.fromFile(File(requireContext().cacheDir, destinationFileName))

            val options = UCrop.Options()
            // 获取屏幕实际尺寸用于裁剪
            val displayMetrics = resources.displayMetrics
            val screenWidth = displayMetrics.widthPixels
            val screenHeight = displayMetrics.heightPixels

            // 美化裁剪UI
            options.setToolbarColor(getToolbarColor(requireContext()))
            options.setStatusBarColor(getToolbarColor(requireContext()))
            options.setActiveControlsWidgetColor(getToolbarColor(requireContext()))
            options.setToolbarWidgetColor(Color.WHITE)

            // 重要：使用withAspectRatio固定裁剪框为屏幕比例
            val ucropIntent = UCrop.of(sourceUri, destinationUri)
                .withAspectRatio(screenWidth.toFloat(), screenHeight.toFloat()) // 固定裁剪比例为屏幕尺寸
                .withMaxResultSize(screenWidth * 2, screenHeight * 2) // 确保图片质量足够高
                .withOptions(options)
                .getIntent(requireContext())
            ucropActivityResultLauncher.launch(ucropIntent)
        }

        // 获取工具栏颜色以保持UI一致性
        private fun getToolbarColor(context: Context): Int {
            val colorStr = context.getSharedPreferences("ui_prefs", Context.MODE_PRIVATE)
                .getString("toolbar_color", "#6200EE") ?: "#6200EE"
            return Color.parseColor(colorStr)
        }

        @Throws(IOException::class)
        private fun createImageFile(): File {
            // Create an image file name
            val timeStamp: String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val storageDir: File? = requireActivity().getExternalFilesDir(null) // Use app-specific directory
            return File.createTempFile(
                "JPEG_${timeStamp}_", /* prefix */
                ".jpg", /* suffix */
                storageDir /* directory */
            ).apply {
                // Save a file: path for use with ACTION_VIEW intents
                // currentPhotoPath = absolutePath // Not needed if using URI directly
            }
        }

        // private var selectingDarkWallpaper: Boolean = false // Moved to class level

        companion object {
            private const val WALLPAPER_PREFS = "wallpaper_prefs"
            private const val PREF_WALLPAPER_LIGHT_URI = "wallpaper_light_uri"
            private const val PREF_WALLPAPER_DARK_URI = "wallpaper_dark_uri"
            private const val PRESETS_BASE_URL =
                "https://raw.githubusercontent.com/yin-hush/DeepLink/main/presets/"
        }

        private fun exportBackup(uri: Uri) {
            try {
                requireContext().contentResolver.openOutputStream(uri)?.use { outputStream ->
                    val backupData = createBackupData()
                    outputStream.write(backupData.toString(2).toByteArray())
                    Toast.makeText(requireContext(), "备份成功", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(requireContext(), "备份失败: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }

        private fun importBackup(uri: Uri) {
            try {
                requireContext().contentResolver.openInputStream(uri)?.use { inputStream ->
                    val jsonString = inputStream.bufferedReader().readText()
                    restoreFromBackup(jsonString)
                    Toast.makeText(requireContext(), "恢复成功", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(requireContext(), "恢复失败: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }

        private fun createBackupData(): JSONObject {
            val rootObject = JSONObject()

            // Backup groups
            val groupsArray = org.json.JSONArray()
            searchViewModel.allGroups.value.forEach { group ->
                val groupObject = JSONObject().apply {
                    put("id", group.id)
                    put("name", group.name)
                    put("isExpanded", group.isExpanded)
                    put("orderIndex", group.orderIndex)
                    put("color", group.color) // Backup color
                }
                groupsArray.put(groupObject)
            }
            rootObject.put("groups", groupsArray)

            // Backup URLs
            val urlsArray = org.json.JSONArray()
            searchViewModel.allUrls.value.forEach { url ->
                val urlObject = JSONObject().apply {
                    put("id", url.id)
                    put("name", url.name)
                    put("urlPattern", url.urlPattern)
                    put("isEnabled", url.isEnabled)
                    put("orderIndex", url.orderIndex)
                    put("groupId", url.groupId)
                    put("packageName", url.packageName)
                }
                urlsArray.put(urlObject)
            }
            rootObject.put("urls", urlsArray)

            // Backup wallpapers
            val wallpaperPrefs = requireContext().getSharedPreferences(WALLPAPER_PREFS, Context.MODE_PRIVATE)
            val lightWallpaper = wallpaperPrefs.getString(PREF_WALLPAPER_LIGHT_URI, null)
            val darkWallpaper = wallpaperPrefs.getString(PREF_WALLPAPER_DARK_URI, null)
            val wallpaperObject = JSONObject().apply {
                put("light", lightWallpaper)
                put("dark", darkWallpaper)
            }
            rootObject.put("wallpapers", wallpaperObject)

            return rootObject
        }

        private fun restoreFromBackup(jsonString: String) {
            val rootObject = JSONObject(jsonString)

            // Restore groups
            val groupsArray = rootObject.getJSONArray("groups")
            val groups = mutableListOf<com.yinhush.fasts.data.UrlGroup>()
            for (i in 0 until groupsArray.length()) {
                val groupObject = groupsArray.getJSONObject(i)
                groups.add(
                    com.yinhush.fasts.data.UrlGroup(
                        id = groupObject.getLong("id"),
                        name = groupObject.getString("name"),
                        isExpanded = groupObject.getBoolean("isExpanded"),
                        orderIndex = groupObject.getInt("orderIndex"),
                        color = if (groupObject.has("color")) groupObject.getString("color") else null // Restore color
                    )
                )
            }

            // Restore URLs
            val urlsArray = rootObject.getJSONArray("urls")
            val urls = mutableListOf<com.yinhush.fasts.data.SearchUrl>()
            for (i in 0 until urlsArray.length()) {
                val urlObject = urlsArray.getJSONObject(i)
                urls.add(
                    com.yinhush.fasts.data.SearchUrl(
                        id = urlObject.getLong("id"),
                        name = urlObject.getString("name"),
                        urlPattern = urlObject.getString("urlPattern"),
                        isEnabled = urlObject.getBoolean("isEnabled"),
                        orderIndex = urlObject.getInt("orderIndex"),
                        groupId = urlObject.getLong("groupId"),
                        packageName = if (urlObject.has("packageName")) urlObject.getString("packageName") else ""
                    )
                )
            }

            searchViewModel.restoreFromBackup(groups, urls)

            // Restore wallpapers
            if (rootObject.has("wallpapers")) {
                val wallpaperObject = rootObject.getJSONObject("wallpapers")
                val lightWallpaper = wallpaperObject.optString("light", null)
                val darkWallpaper = wallpaperObject.optString("dark", null)
                val wallpaperPrefs = requireContext().getSharedPreferences(WALLPAPER_PREFS, Context.MODE_PRIVATE).edit()
                if (lightWallpaper != null) {
                    wallpaperPrefs.putString(PREF_WALLPAPER_LIGHT_URI, lightWallpaper)
                } else {
                    wallpaperPrefs.remove(PREF_WALLPAPER_LIGHT_URI)
                }
                if (darkWallpaper != null) {
                    wallpaperPrefs.putString(PREF_WALLPAPER_DARK_URI, darkWallpaper)
                } else {
                    wallpaperPrefs.remove(PREF_WALLPAPER_DARK_URI)
                }
                wallpaperPrefs.apply()
            }
        }

        /**
         * 优先走 GitHub API（raw.githubusercontent.com 在国内常被 DNS/网络拦截），
         * 失败后再回退 raw 与公共镜像。
         */
        private fun fetchPresetFile(fileName: String): String {
            val apiUrl = "https://api.github.com/repos/yin-hush/DeepLink/contents/presets/$fileName"
            try {
                val conn = URL(apiUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.requestMethod = "GET"
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("User-Agent", "FASTS")
                val response = conn.inputStream.bufferedReader().readText()
                val content = JSONObject(response).optString("content", "")
                if (content.isNotBlank()) {
                    return String(Base64.decode(content, Base64.DEFAULT), Charsets.UTF_8)
                }
            } catch (_: Exception) {
            }

            val rawUrl = PRESETS_BASE_URL + fileName
            for (url in listOf(rawUrl, "https://ghproxy.net/$rawUrl")) {
                try {
                    val conn = URL(url).openConnection() as HttpURLConnection
                    conn.connectTimeout = 8000
                    conn.readTimeout = 8000
                    conn.setRequestProperty("User-Agent", "FASTS")
                    val text = conn.inputStream.bufferedReader().readText()
                    if (text.isNotBlank()) return text
                } catch (_: Exception) {
                }
            }
            throw IOException("无法读取 $fileName，请检查网络或 GitHub 连接")
        }

        private fun readPresetFromAsset(): String? {
            return try {
                requireContext().assets.open("presets/all.json").bufferedReader().use { it.readText() }
            } catch (_: Exception) {
                null
            }
        }

        private fun parsePresetJson(presetText: String): MutableList<PresetGroup> {
            val groups = mutableListOf<PresetGroup>()
            val presetJson = JSONObject(presetText)
            val categories: JSONArray = presetJson.getJSONArray("categories")
            for (i in 0 until categories.length()) {
                val category = categories.getJSONObject(i)
                val categoryName = category.getString("name")
                val color = category.optString("color", "")
                val apps = category.getJSONArray("apps")
                val groupUrls = mutableListOf<SearchUrl>()
                for (j in 0 until apps.length()) {
                    val app = apps.getJSONObject(j)
                    groupUrls.add(
                        SearchUrl(
                            name = app.getString("name"),
                            urlPattern = app.optString("urlPattern", ""),
                            urlPattern2 = app.optString("urlPattern2", ""),
                            isUrl2Selected = app.optBoolean("useWebFallback", false),
                            packageName = app.optString("packageName", ""),
                            groupId = -1,
                            orderIndex = j,
                            isEnabled = true,
                            useTextIcon = app.optBoolean("useTextIcon", false),
                            userAgent = "mobile"
                        )
                    )
                }
                groups.add(PresetGroup(categoryName, color.ifBlank { null }, groupUrls))
            }
            return groups
        }

        /**
         * 优先读 GitHub 的 presets/all.json；失败则读 APK 内置的同名文件；再失败用精简内置预设。
         */
        private fun loadPresetFromGithub() {
            Toast.makeText(requireContext(), "正在读取预设…", Toast.LENGTH_SHORT).show()
            CoroutineScope(Dispatchers.IO).launch {
                var groups = mutableListOf<PresetGroup>()
                var source = "GitHub"

                try {
                    groups = parsePresetJson(fetchPresetFile("all.json"))
                } catch (_: Exception) {
                    val assetText = readPresetFromAsset()
                    if (!assetText.isNullOrBlank()) {
                        try {
                            groups = parsePresetJson(assetText)
                            source = "内置预设文件"
                        } catch (_: Exception) {
                        }
                    }
                }

                if (groups.isEmpty()) {
                    groups = buildFallbackPresets().toMutableList()
                    source = "内置精简预设"
                }

                val labels = mutableListOf<String>()
                val groupIndexes = mutableListOf<Int>()
                val allUrls = mutableListOf<SearchUrl>()
                groups.forEachIndexed { groupIndex, group ->
                    group.urls.forEach { url ->
                        labels.add("${group.name} · ${url.name}")
                        groupIndexes.add(groupIndex)
                        allUrls.add(url)
                    }
                }

                withContext(Dispatchers.Main) {
                    if (source != "GitHub") {
                        Toast.makeText(requireContext(), "已使用$source（${labels.size} 项）", Toast.LENGTH_SHORT).show()
                    }
                    showPresetImportDialog(groups, labels, groupIndexes, allUrls, source)
                }
            }
        }

        private fun buildFallbackPresets(): List<PresetGroup> {
            fun app(name: String, pkg: String, pattern: String, web: String, useWeb: Boolean = false) = SearchUrl(
                name = name,
                urlPattern = pattern,
                urlPattern2 = web,
                packageName = pkg,
                groupId = -1,
                isEnabled = true,
                isUrl2Selected = useWeb,
                userAgent = "mobile"
            )
            return listOf(
                PresetGroup("购物", "#FF0000", listOf(
                    app("淘宝", "com.taobao.taobao", "taobao://s.taobao.com/search?q=%s", "https://s.taobao.com/search?q=%s"),
                    app("京东", "com.jingdong.app.mall", "openapp.jdmobile://virtual?params=%7B%22category%22%3A%22jump%22%2C%22des%22%3A%22productList%22%2C%22keyWord%22%3A%22%s%22%2C%22from%22%3A%22search%22%7D", "https://search.jd.com/Search?keyword=%s"),
                    app("拼多多", "com.xunmeng.pinduoduo", "pinduoduo://com.xunmeng.pinduoduo/search_result.html?search_key=%s", "https://mobile.yangkeduo.com/search_result.html?search_key=%s")
                )),
                PresetGroup("视频", "#E91E63", listOf(
                    app("哔哩哔哩", "tv.danmaku.bili", "bilibili://search?keyword=%s", "https://search.bilibili.com/all?keyword=%s"),
                    app("抖音", "com.ss.android.ugc.aweme", "snssdk1128://search?keyword=%s", "https://www.douyin.com/search/%s"),
                    app("腾讯视频", "com.tencent.qqlive", "tenvideo://search?keyword=%s", "https://v.qq.com/x/search/?q=%s")
                )),
                PresetGroup("音乐", "#673AB7", listOf(
                    app("网易云音乐", "com.netease.cloudmusic", "orpheus://search?keyword=%s", "https://music.163.com/#/search/m/?s=%s", true),
                    app("QQ音乐", "com.tencent.qqmusic", "qqmusic://qq.com/ui/search?key=%s", "https://y.qq.com/n/ryqq/search?w=%s"),
                    app("酷狗音乐", "com.kugou.android", "kugou://search?keyword=%s", "https://www.kugou.com/yy/html/search.html#searchType=song&searchKeyWord=%s", true)
                ))
            )
        }

        private fun showPresetImportDialog(
            groups: List<PresetGroup>,
            labels: List<String>,
            groupIndexes: List<Int>,
            allUrls: List<SearchUrl>,
            source: String = "GitHub"
        ) {
            // 使用自定义视图：固定高度的 ListView，避免 AlertDialog 在 wrap_content 下把列表压成 0 高度
            val dialogView = layoutInflater.inflate(R.layout.dialog_preset_import, null)
            dialogView.findViewById<TextView>(R.id.textPresetInfo).text =
                "来源：$source，共 ${labels.size} 个 App（点击勾选，可多选）"
            val listView = dialogView.findViewById<ListView>(R.id.listPresets)
            listView.adapter = ArrayAdapter(
                requireContext(),
                android.R.layout.simple_list_item_multiple_choice,
                labels
            )
            AlertDialog.Builder(requireContext())
                .setTitle("创建预设链接")
                .setView(dialogView)
                .setPositiveButton("导入") { _, _ ->
                    val selectedByGroup = mutableMapOf<Int, MutableList<SearchUrl>>()
                    val positions = listView.checkedItemPositions
                    for (i in labels.indices) {
                        if (positions.get(i)) {
                            selectedByGroup.getOrPut(groupIndexes[i]) { mutableListOf() }.add(allUrls[i])
                        }
                    }
                    if (selectedByGroup.isEmpty()) {
                        Toast.makeText(requireContext(), "请先勾选至少一个 App", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                    val presets = selectedByGroup.mapNotNull { (index, urls) ->
                        groups.getOrNull(index)?.copy(urls = urls)
                    }
                    val total = presets.sumOf { it.urls.size }
                    searchViewModel.importPresetGroups(presets)
                    Toast.makeText(requireContext(), "正在导入 $total 个预设…", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("取消", null)
                .show()
        }

        private fun checkLatestVersion() {
            // 使用协程避免阻塞
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val url = URL("https://api.github.com/repos/yin-hush/DeepLink/releases/latest")
                    val conn = url.openConnection() as HttpURLConnection
                    conn.connectTimeout = 5000
                    conn.readTimeout = 5000
                    conn.requestMethod = "GET"
                    conn.setRequestProperty("Accept", "application/vnd.github+json")

                    val response = conn.inputStream.bufferedReader().readText()
                    val json = JSONObject(response)
                    val latestTag = json.optString("tag_name", json.optString("name", ""))
                    val htmlUrl = json.optString("html_url")

                    withContext(Dispatchers.Main) {
                        val current = BuildConfig.VERSION_NAME
                        if (latestTag.isNotEmpty() && latestTag.removePrefix("v") > current) {
                            AlertDialog.Builder(requireContext())
                                .setTitle("发现新版本 $latestTag")
                                .setMessage("是否前往下载？")
                                .setPositiveButton("打开网页") { _, _ ->
                                    val intent = Intent(Intent.ACTION_VIEW, htmlUrl.toUri()) // Changed from Uri.parse(htmlUrl)
                                    startActivity(intent)
                                }
                                .setNegativeButton("取消", null)
                                .show()
                        } else {
                            Toast.makeText(requireContext(), "已是最新版本", Toast.LENGTH_SHORT).show()
                        }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(requireContext(), "检查更新失败: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        private fun saveWallpaperUri(uri: Uri) { // Renamed from handleWallpaperSelected
            val key = if (selectingDarkWallpaper) PREF_WALLPAPER_DARK_URI else PREF_WALLPAPER_LIGHT_URI
            try {
                // Request persistent read permission only for content URIs
                if (ContentResolver.SCHEME_CONTENT == uri.scheme) {
                    val takeFlags: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION
                    requireContext().contentResolver.takePersistableUriPermission(uri, takeFlags)
                }
            } catch (_: SecurityException) { // Changed e to _
                // already persisted or not grantable, or it's a file URI from cache
                // Toast.makeText(requireContext(), "无法获取图片权限: ${e.message}", Toast.LENGTH_SHORT).show()
                // Log.e("SettingsFragment", "Error taking persistable URI permission", e)
            }
            requireContext().getSharedPreferences(WALLPAPER_PREFS, Context.MODE_PRIVATE) // Changed from Context.MODE_PRIVATE
                .edit { putString(key, uri.toString()) } // Changed to KTX
            Toast.makeText(requireContext(), "壁纸已设置", Toast.LENGTH_SHORT).show()
            // The wallpaper will be applied when MainActivity resumes or if UiUtils.applyWallpaper is called.
        }

        private fun clearWallpaper(isDark: Boolean) {
            val key = if (isDark) PREF_WALLPAPER_DARK_URI else PREF_WALLPAPER_LIGHT_URI
            requireContext().getSharedPreferences(WALLPAPER_PREFS, Context.MODE_PRIVATE).edit {
                remove(key)
            }
            Toast.makeText(requireContext(), "壁纸已删除", Toast.LENGTH_SHORT).show()
        }

        /**
         * 设置 DeepSeek 相关的偏好设置
         */
        private fun setupDeepSeekPreferences() {
            val deepSeekPrefs = requireContext().getSharedPreferences("deepseek_prefs", Context.MODE_PRIVATE)
            
            // DeepSeek 启用开关
            val deepSeekEnabledSwitch = findPreference<SwitchPreferenceCompat>("pref_deepseek_enabled")
            deepSeekEnabledSwitch?.apply {
                isChecked = deepSeekPrefs.getBoolean("deepseek_enabled", true)
                setOnPreferenceChangeListener { _, newValue ->
                    val enabled = newValue as Boolean
                    deepSeekPrefs.edit { putBoolean("deepseek_enabled", enabled) }
                    Toast.makeText(requireContext(),
                        if (enabled) "DeepSeek 已启用，返回主界面即生效" else "DeepSeek 已禁用",
                        Toast.LENGTH_SHORT).show()
                    true
                }
            }
            
            // 登录 DeepSeek
            findPreference<Preference>("pref_deepseek_login")?.setOnPreferenceClickListener {
                // 启用 DeepSeek 并返回主界面让用户登录
                deepSeekPrefs.edit { 
                    putBoolean("deepseek_enabled", true)
                    putBoolean("deepseek_expanded", true) // 确保展开
                }
                deepSeekEnabledSwitch?.isChecked = true
                Toast.makeText(requireContext(), "请返回主界面在 DeepSeek 区域登录", Toast.LENGTH_LONG).show()
                // 返回主界面
                activity?.finish()
                true
            }
            
            // 清除 DeepSeek 数据
            findPreference<Preference>("pref_deepseek_clear_data")?.setOnPreferenceClickListener {
                AlertDialog.Builder(requireContext())
                    .setTitle("清除 DeepSeek 数据")
                    .setMessage("这将清除 DeepSeek 的登录状态和所有缓存数据，确定继续吗？")
                    .setPositiveButton("确定") { _, _ ->
                        // 清除 Cookie
                        val cookieManager = android.webkit.CookieManager.getInstance()
                        cookieManager.removeAllCookies(null)
                        cookieManager.flush()
                        
                        // 清除 WebView 缓存
                        android.webkit.WebStorage.getInstance().deleteAllData()
                        
                        // 清除偏好设置中的 Cookie
                        deepSeekPrefs.edit { 
                            remove("deepseek_cookie")
                        }
                        
                        Toast.makeText(requireContext(), "DeepSeek 数据已清除", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("取消", null)
                    .show()
                true
            }
        }
    }
}
