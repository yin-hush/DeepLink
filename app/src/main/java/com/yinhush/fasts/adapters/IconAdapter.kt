package com.yinhush.fasts.adapters

import android.content.ClipData
import android.view.DragEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.yinhush.fasts.R
import com.yinhush.fasts.data.SearchUrl
import com.yinhush.fasts.utils.IconLoader

class IconAdapter(
    private val onIconStateChanged: (SearchUrl) -> Unit,
    private val onIconClick: (SearchUrl) -> Unit,
    private val onIconDirectClick: (SearchUrl) -> Unit,
    private val onEditIconClick: (SearchUrl) -> Unit,
    private val onIconMovedToGroup: (SearchUrl, Long, Int) -> Unit,
    private val itemTouchHelperProvider: () -> ItemTouchHelper
) : ListAdapter<SearchUrl, IconAdapter.IconViewHolder>(IconDiffCallback()) {

    private var isEditMode = false
    private var isSingleMode = false
    private var currentGroupId: Long = -1

    fun setGroupId(groupId: Long) {
        currentGroupId = groupId
    }

    fun setSingleMode(singleMode: Boolean) {
        if (isSingleMode != singleMode) {
            isSingleMode = singleMode
            notifyDataSetChanged()
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): IconViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_url_icon, parent, false)
        return IconViewHolder(view)
    }

    override fun onBindViewHolder(holder: IconViewHolder, position: Int) {
        val searchUrl = getItem(position)
        holder.bind(searchUrl, isEditMode)
    }

    fun setEditMode(editMode: Boolean) {
        if (isEditMode != editMode) {
            isEditMode = editMode
            notifyDataSetChanged()
        }
    }

    inner class IconViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val imageViewIcon: ImageView = itemView.findViewById(R.id.imageViewIcon)
        private val textViewUrlName: TextView = itemView.findViewById(R.id.textViewUrlName)
        private val iconEditButton: ImageView = itemView.findViewById(R.id.iconEditButton)

        fun bind(searchUrl: SearchUrl, isEditMode: Boolean) {
            textViewUrlName.text = searchUrl.name
            IconLoader.loadIcon(itemView.context, searchUrl, imageViewIcon)

            iconEditButton.visibility = if (isEditMode) View.VISIBLE else View.GONE
            iconEditButton.setOnClickListener { onEditIconClick(searchUrl) }

            itemView.setOnClickListener {
                if (isSingleMode) {
                    // 单点模式：单击图标直接用该 App 搜索，不改变勾选状态
                    onIconDirectClick(searchUrl)
                } else {
                    // Immediately update the UI
                    searchUrl.isEnabled = !searchUrl.isEnabled
                    updateIconVisualState(imageViewIcon, searchUrl.isEnabled)

                    // Notify for background data update
                    onIconStateChanged(searchUrl)

                    // Handle the original click action (e.g., for double-click)
                    onIconClick(searchUrl)
                }
            }

            itemView.setOnLongClickListener {
                // 拖动可跨分组；放到另一个分组或另一个图标上即可移动/排序
                val data = ClipData.newPlainText("fasts_url_id", searchUrl.id.toString())
                itemView.startDrag(data, View.DragShadowBuilder(itemView), searchUrl, 0)
                true
            }

            itemView.setOnDragListener { _, event ->
                when (event.action) {
                    DragEvent.ACTION_DRAG_STARTED -> true
                    DragEvent.ACTION_DROP -> {
                        val dragged = event.localState as? SearchUrl
                        if (dragged != null && dragged.id != searchUrl.id && currentGroupId >= 0) {
                            onIconMovedToGroup(dragged, currentGroupId, searchUrl.orderIndex)
                        }
                        true
                    }
                    else -> true
                }
            }

            // 单点模式不展示任何勾选框/选中态，整个图标区域都是跳转热区
            if (isSingleMode) {
                imageViewIcon.isSelected = false
                imageViewIcon.alpha = 1.0f
                imageViewIcon.scaleX = 1.0f
                imageViewIcon.scaleY = 1.0f
                imageViewIcon.background = null
            } else {
                updateIconVisualState(imageViewIcon, searchUrl.isEnabled)
            }
        }

        fun updateIconVisualState(imageView: ImageView, isSelected: Boolean) {
            imageView.isSelected = isSelected
            if (isSelected) {
                imageView.alpha = 1.0f
                imageView.scaleX = 1.15f
                imageView.scaleY = 1.15f
                imageView.background = androidx.core.content.ContextCompat.getDrawable(
                    imageView.context, R.drawable.selected_icon_background
                )
            } else {
                imageView.alpha = 0.7f
                imageView.scaleX = 1.0f
                imageView.scaleY = 1.0f
                imageView.background = null
            }
        }
    }
}

class IconDiffCallback : DiffUtil.ItemCallback<SearchUrl>() {
    override fun areItemsTheSame(oldItem: SearchUrl, newItem: SearchUrl): Boolean {
        return oldItem.id == newItem.id
    }

    override fun areContentsTheSame(oldItem: SearchUrl, newItem: SearchUrl): Boolean {
        return oldItem == newItem
    }
}
