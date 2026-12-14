package com.yinhush.fasts

import android.util.Log
import androidx.lifecycle.*
import com.yinhush.fasts.data.PresetGroup
import com.yinhush.fasts.data.SearchUrl
import com.yinhush.fasts.data.SearchUrlRepository
import com.yinhush.fasts.data.UrlGroup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SearchViewModel(private val repository: SearchUrlRepository) : ViewModel() {

    private val TAG = "SearchViewModel"

    private val _allUrls = MutableStateFlow<List<SearchUrl>>(emptyList())
    val allUrls: StateFlow<List<SearchUrl>> = _allUrls.asStateFlow()

    private val _allGroups = MutableStateFlow<List<UrlGroup>>(emptyList())
    val allGroups: StateFlow<List<UrlGroup>> = _allGroups.asStateFlow()

    val groupedItems: StateFlow<List<UrlGroup>> = _allGroups
        .combine(_allUrls) { groups, urls ->
            groups.map { group ->
                val newGroup = group.copy()
                newGroup.urls = urls.filter { it.groupId == group.id }.sortedBy { it.orderIndex }
                newGroup
            }.sortedBy { it.orderIndex }
        }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    init {
        viewModelScope.launch {
            // Ensure the database is initialized before loading data
            repository.initializeDatabaseIfFirstLaunch()

            // Load initial data from the repository.
            // After this, the StateFlows in the ViewModel are the single source of truth for the UI.
            // Database updates become "fire and forget" to prevent UI state rebound.
            _allUrls.value = repository.allUrls.first()
            _allGroups.value = repository.allGroups.first()
        }
    }

    fun insert(searchUrl: SearchUrl) = viewModelScope.launch {
        try {
            val maxOrderIndex = _allUrls.value.filter { it.groupId == searchUrl.groupId }.mapNotNull { it.orderIndex }.maxOrNull() ?: -1
            val newUrl = searchUrl.copy(orderIndex = maxOrderIndex + 1)
            val newId = repository.insert(newUrl)
            val finalUrl = newUrl.copy(id = newId)
            _allUrls.update { it + finalUrl }
            Log.d(TAG, "Inserted URL: ${finalUrl.name}")
        } catch (e: Exception) {
            Log.e(TAG, "Error inserting URL: ${searchUrl.name}", e)
        }
    }

    fun updateUrl(searchUrl: SearchUrl) {
        // Optimistic update
        _allUrls.update { currentUrls ->
            currentUrls.map { if (it.id == searchUrl.id) searchUrl else it }
        }

        // Database update
        viewModelScope.launch {
            try {
                repository.update(searchUrl)
                Log.d(TAG, "Updated URL: ${searchUrl.name}")
            } catch (e: Exception) {
                Log.e(TAG, "Error updating URL: ${searchUrl.name}", e)
            }
        }
    }

    fun updateAutoCookieForUrl(urlId: Long, autoCookie: String) {
        _allUrls.update { currentUrls ->
            currentUrls.map {
                if (it.id == urlId) {
                    it.copy(autoCookie = autoCookie)
                } else {
                    it
                }
            }
        }
        viewModelScope.launch {
            try {
                repository.updateAutoCookie(urlId, autoCookie)
                Log.d(TAG, "Updated auto cookie for URL ID: $urlId")
            } catch (e: Exception) {
                Log.e(TAG, "Error updating auto cookie for URL ID: $urlId", e)
            }
        }
    }

    fun updateUrlStateInBackground(searchUrl: SearchUrl) {
        // Optimistic update to ensure StateFlow is the source of truth.
        _allUrls.update { currentUrls ->
            currentUrls.map { if (it.id == searchUrl.id) searchUrl else it }
        }

        viewModelScope.launch {
            try {
                repository.update(searchUrl)
                Log.d(TAG, "Updated URL state in background: ${searchUrl.name}, isEnabled: ${searchUrl.isEnabled}")
            } catch (e: Exception) {
                Log.e(TAG, "Error updating URL state in background: ${searchUrl.name}", e)
            }
        }
    }

    fun updateCookieForUrl(id: Long, cookies: String) {
        viewModelScope.launch {
            repository.updateCookie(id, cookies)
        }
    }

    fun delete(searchUrl: SearchUrl) {
        // Optimistic update
        _allUrls.update { currentUrls ->
            currentUrls.filterNot { it.id == searchUrl.id }
        }

        // Database update
        viewModelScope.launch {
            try {
                repository.delete(searchUrl)
                Log.d(TAG, "Deleted URL: ${searchUrl.name}")
            } catch (e: Exception) {
                Log.e(TAG, "Error deleting URL: ${searchUrl.name}", e)
            }
        }
    }

    fun updateUrlsOrder(orderedUrls: List<SearchUrl>, targetGroupId: Long? = null) {
        if (orderedUrls.isEmpty()) return

        val finalListToUpdate = orderedUrls.mapIndexed { index, url ->
            url.copy(orderIndex = index, groupId = targetGroupId ?: url.groupId)
        }

        // Optimistic update
        _allUrls.update { currentUrls ->
            val updatedIds = finalListToUpdate.map { it.id }.toSet()
            val otherUrls = currentUrls.filterNot { it.id in updatedIds }
            otherUrls + finalListToUpdate
        }

        // Database update
        viewModelScope.launch {
            try {
                repository.updateAllUrls(finalListToUpdate)
                Log.d(TAG, "Updated order for ${finalListToUpdate.size} URLs")
            } catch (e: Exception) {
                Log.e(TAG, "Error updating URLs order", e)
                // Revert on error - this is complex, for now, we log the error
                // A full revert would require storing the pre-update state.
            }
        }
    }

    fun addGroup(groupName: String) = viewModelScope.launch {
        try {
            if (groupName.isBlank()) {
                Log.w(TAG, "Attempted to add group with blank name")
                return@launch
            }

            val maxOrderIndex = _allGroups.value.mapNotNull { it.orderIndex }.maxOrNull() ?: -1
            val newGroup = UrlGroup(name = groupName, orderIndex = maxOrderIndex + 1)
            val newId = repository.insertGroup(newGroup)
            val finalGroup = newGroup.copy(id = newId)
            _allGroups.update { it + finalGroup }
            Log.d(TAG, "Added new group: $groupName")
        } catch (e: Exception) {
            Log.e(TAG, "Error adding group: $groupName", e)
        }
    }

    fun deleteGroup(group: UrlGroup) {
        // 立即从界面状态移除分组及其链接，无需重启
        _allGroups.update { current -> current.filterNot { it.id == group.id } }
        _allUrls.update { current -> current.filterNot { it.groupId == group.id } }

        viewModelScope.launch {
            try {
                repository.deleteGroup(group)
                Log.d(TAG, "Deleted group: ${group.name}")
            } catch (e: Exception) {
                Log.e(TAG, "Error deleting group: ${group.name}", e)
            }
        }
    }

    fun updateGroupExpanded(group: UrlGroup, isExpanded: Boolean) {
        val updatedGroup = group.copy(isExpanded = isExpanded)
        _allGroups.update { currentGroups ->
            currentGroups.map { if (it.id == updatedGroup.id) updatedGroup else it }
        }

        viewModelScope.launch {
            try {
                repository.updateGroup(updatedGroup)
                Log.d(TAG, "Updated group expansion in background: ${updatedGroup.name}, expanded: $isExpanded")
            } catch (e: Exception) {
                Log.e(TAG, "Error updating group expansion: ${updatedGroup.name}", e)
            }
        }
    }

    fun updateGroupSelected(group: UrlGroup, isSelected: Boolean) {
        val urlsToUpdate = _allUrls.value
            .filter { it.groupId == group.id }
            .map { it.copy(isEnabled = isSelected) }

        if (urlsToUpdate.isEmpty()) {
            return
        }

        val groupUrlIds = urlsToUpdate.map { it.id }.toSet()
        _allUrls.update { currentUrls ->
            currentUrls.filterNot { it.id in groupUrlIds } + urlsToUpdate
        }

        viewModelScope.launch {
            try {
                repository.updateAllUrls(urlsToUpdate)
                Log.d(TAG, "Updated group selection in background: ${group.name}, selected: $isSelected")
            } catch (e: Exception) {
                Log.e(TAG, "Error updating group selection: ${group.name}", e)
            }
        }
    }

    fun updateGroupsOrder(orderedGroups: List<UrlGroup>) {
        val updatedGroups = orderedGroups.mapIndexed { index, group ->
            group.copy(orderIndex = index)
        }
        if (updatedGroups.isEmpty()) return

        // Optimistic update
        _allGroups.value = updatedGroups

        // Database update
        viewModelScope.launch {
            try {
                repository.updateGroups(updatedGroups)
                Log.d(TAG, "Updated groups order")
            } catch (e: Exception) {
                Log.e(TAG, "Error updating groups order", e)
                // Revert on error
            }
        }
    }

    fun moveUrlToGroup(url: SearchUrl, newGroupId: Long, newOrderInGroup: Int) {
        val currentAllUrls = allUrls.value

        val oldGroupUrls = currentAllUrls
            .filter { it.groupId == url.groupId && it.id != url.id }
            .sortedBy { it.orderIndex }
            .mapIndexed { index, searchUrl -> searchUrl.copy(orderIndex = index) }

        val newGroupInitialUrls = currentAllUrls
            .filter { it.groupId == newGroupId && it.id != url.id }
            .sortedBy { it.orderIndex }
            .toMutableList()

        val movedUrlFinal = url.copy(groupId = newGroupId, orderIndex = newOrderInGroup)
        if (newOrderInGroup >= newGroupInitialUrls.size) {
            newGroupInitialUrls.add(movedUrlFinal)
        } else {
            newGroupInitialUrls.add(newOrderInGroup, movedUrlFinal)
        }
        val newGroupFinalUrls = newGroupInitialUrls.mapIndexed { index, searchUrl -> searchUrl.copy(orderIndex = index) }

        val urlsToUpdate = mutableListOf<SearchUrl>()
        urlsToUpdate.addAll(oldGroupUrls)
        urlsToUpdate.addAll(newGroupFinalUrls)
        val finalUpdates = urlsToUpdate.distinctBy { it.id }

        val updatedIds = finalUpdates.map { it.id }.toSet()
        _allUrls.update { current -> current.filterNot { it.id in updatedIds } + finalUpdates }

        viewModelScope.launch {
            repository.updateAllUrls(finalUpdates)
        }
    }

    fun getUrlsByGroupId(groupId: Long): List<SearchUrl> {
        return allUrls.value.filter { it.groupId == groupId }.sortedBy { it.orderIndex }
    }

    fun updateUrls(urls: List<SearchUrl>) {
        val updatedIds = urls.map { it.id }.toSet()
        _allUrls.update { current -> current.filterNot { it.id in updatedIds } + urls }
        viewModelScope.launch {
            repository.updateAllUrls(urls)
        }
    }

    fun restoreFromBackup(groups: List<UrlGroup>, urls: List<SearchUrl>) {
        // 备份恢复后立即刷新界面，不再依赖重启
        _allGroups.value = groups.sortedBy { it.orderIndex }
        _allUrls.value = urls.sortedBy { it.orderIndex }

        viewModelScope.launch {
            repository.deleteAllGroups()
            repository.deleteAllUrls()

            groups.forEach { group ->
                repository.insertGroupWithId(group)
            }

            urls.forEach { url ->
                repository.insertUrlWithId(url)
            }
        }
    }

    /**
     * 导入 GitHub 预设链接：同名分组复用，同名链接跳过，立即刷新界面
     */
    fun importPresetGroups(presets: List<PresetGroup>) = viewModelScope.launch {
        var addedCount = 0
        for (preset in presets) {
            if (preset.urls.isEmpty()) continue

            var group = _allGroups.value.find { it.name == preset.name }
            if (group == null) {
                val newGroup = UrlGroup(
                    name = preset.name,
                    orderIndex = (_allGroups.value.maxOfOrNull { it.orderIndex } ?: -1) + 1,
                    color = preset.color
                )
                val newId = repository.insertGroup(newGroup)
                group = newGroup.copy(id = newId)
                _allGroups.update { it + group!! }
            }

            val existingUrls = _allUrls.value.filter { it.groupId == group!!.id }
            val newUrls = mutableListOf<SearchUrl>()
            for (presetUrl in preset.urls) {
                val duplicated = (existingUrls + newUrls).any {
                    it.name == presetUrl.name && it.urlPattern == presetUrl.urlPattern
                }
                if (duplicated) continue

                val prepared = presetUrl.copy(
                    groupId = group!!.id,
                    orderIndex = (existingUrls + newUrls).maxOfOrNull { it.orderIndex }?.plus(1) ?: 0,
                    isEnabled = true
                )
                val newId = repository.insert(prepared)
                newUrls.add(prepared.copy(id = newId))
            }

            if (newUrls.isNotEmpty()) {
                _allUrls.update { it + newUrls }
                addedCount += newUrls.size
            }
        }
        _presetImportResult.postValue(addedCount)
    }

    fun updateGroup(group: UrlGroup) {
        // Optimistic update
        _allGroups.update { currentGroups ->
            currentGroups.map { if (it.id == group.id) group else it }
        }

        // Database update
        viewModelScope.launch {
            repository.updateGroup(group)
        }
    }

    fun updateIconOrderInGroup(orderedUrls: List<SearchUrl>) {
        if (orderedUrls.isEmpty()) return

        val urlsToUpdate = orderedUrls.mapIndexed { index, url ->
            url.copy(orderIndex = index)
        }

        // Optimistic update
        val groupId = urlsToUpdate.firstOrNull()?.groupId
        if (groupId != null) {
            _allUrls.update { currentUrls ->
                // Remove old versions of the reordered URLs and add the new versions.
                val otherGroupUrls = currentUrls.filter { it.groupId != groupId }
                otherGroupUrls + urlsToUpdate
            }
        }

        // Database update
        viewModelScope.launch {
            try {
                repository.updateAllUrls(urlsToUpdate)
                Log.d(TAG, "Updated icon order in background for group $groupId")
            } catch (e: Exception) {
                Log.e(TAG, "Error updating icon order in group", e)
            }
        }
    }

    // 获取所有启用的URL
    fun getEnabledUrls(): List<SearchUrl> {
        return allUrls.value.filter { it.isEnabled }
    }

    // 设置所有URL的选中状态
    fun setAllSelected(selected: Boolean) {
        val updatedUrls = _allUrls.value.map { it.copy(isEnabled = selected) }
        _allUrls.value = updatedUrls

        viewModelScope.launch {
            try {
                repository.updateAllUrls(updatedUrls)
                Log.d(TAG, "Set all URLs selected in background: $selected")
            } catch (e: Exception) {
                Log.e(TAG, "Error setting all URLs selected: $selected", e)
            }
        }
    }


    private val _groupCheckEvents = MutableLiveData<Pair<UrlGroup, Boolean>>()
    val groupCheckEvents: LiveData<Pair<UrlGroup, Boolean>> = _groupCheckEvents

    private val _presetImportResult = MutableLiveData<Int>()
    val presetImportResult: LiveData<Int> = _presetImportResult
}

class SearchViewModelFactory(private val repository: SearchUrlRepository) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(SearchViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return SearchViewModel(repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
