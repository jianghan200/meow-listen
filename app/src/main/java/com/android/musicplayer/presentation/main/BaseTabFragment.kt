package com.android.musicplayer.presentation.main

import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.annotation.DimenRes
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R

abstract class BaseTabFragment : Fragment() {

    protected lateinit var recyclerView: RecyclerView

    private var emptyStateView: View? = null

    /** 列表底部留白令牌：默认 16dp，浮动按钮会压住列表的页面需要覆盖它。 */
    @get:DimenRes
    protected open val listBottomInset: Int = R.dimen.space_4

    /** 空状态文案（标题, 说明）。 */
    protected open fun emptyStateText(): Pair<Int, Int> = R.string.empty_songs_title to R.string.empty_songs_body

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val context = requireContext()
        val root = FrameLayout(context)

        recyclerView = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            clipToPadding = false
            setPadding(0, 0, 0, resources.getDimensionPixelSize(listBottomInset))
            adapter = createAdapter()
        }
        root.addView(
            recyclerView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val emptyView = inflater.inflate(R.layout.view_empty_state, root, false)
        val (titleRes, descRes) = emptyStateText()
        emptyView.findViewById<TextView>(R.id.empty_state_title).setText(titleRes)
        emptyView.findViewById<TextView>(R.id.empty_state_desc).setText(descRes)
        if (this is SongsFragment) {
            emptyView.findViewById<TextView>(R.id.empty_state_action).apply {
                isVisible = true
                setText(R.string.main_add_folder)
                setOnClickListener { (activity as? MainActivity)?.openFolderPickerForAutoScan() }
            }
        }
        root.addView(
            emptyView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        emptyStateView = emptyView

        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        recyclerView.adapter?.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onChanged() {
                syncEmptyState()
            }

            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) {
                syncEmptyState()
            }

            override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) {
                syncEmptyState()
            }

            override fun onItemRangeChanged(positionStart: Int, itemCount: Int) {
                syncEmptyState()
            }
        })
        syncEmptyState()
        loadData()
    }

    override fun onResume() {
        super.onResume()
        // 每次fragment可见时，主动获取最新数据
        loadData()
    }

    private fun syncEmptyState() {
        val isEmpty = (recyclerView.adapter?.itemCount ?: 0) == 0
        emptyStateView?.isVisible = isEmpty
    }

    abstract fun createAdapter(): RecyclerView.Adapter<*>
    abstract fun loadData()
}
