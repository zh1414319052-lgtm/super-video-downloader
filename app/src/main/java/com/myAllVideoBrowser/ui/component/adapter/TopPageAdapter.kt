package com.myAllVideoBrowser.ui.component.adapter

import android.content.Context
import android.graphics.PorterDuff
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.ContextCompat
import androidx.databinding.DataBindingUtil
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.myAllVideoBrowser.R
import com.myAllVideoBrowser.data.local.room.entity.PageInfo
import com.myAllVideoBrowser.databinding.ItemTopPageBinding

class TopPageAdapter(
    context: Context,
    private var pageInfos: List<PageInfo>,
    private val itemListener: TopPagesListener
) : ArrayAdapter<TopPageAdapter.TopPageViewHolder>(context, R.layout.item_top_page) {
    override fun getView(position: Int, view: View?, parent: ViewGroup): View {
        val binding = if (view == null) {
            val inflater = LayoutInflater.from(parent.context)
            ItemTopPageBinding.inflate(inflater, parent, false)
        } else {
            DataBindingUtil.getBinding(view)
        }

        with(binding) {
            val page = pageInfos[position]
            this?.pageInfo = page
            this?.listener = itemListener

            val placeholder = AppCompatResources.getDrawable(
                context, R.drawable.ic_browser
            )?.mutate()?.apply {
                setColorFilter(
                    ContextCompat.getColor(context, R.color.style_e_primary),
                    PorterDuff.Mode.SRC_IN
                )
            }

            this?.imgIcon?.let { imageView ->
                Glide.with(imageView.context)
                    .load(page.favicon)
                    .placeholder(placeholder)
                    .error(placeholder)
                    .circleCrop()
                    .into(imageView)
            }

            this?.executePendingBindings()
        }

        return binding!!.root
    }

    override fun getItemId(position: Int) = try {
        pageInfos[position].hashCode().toLong()
    } catch (e: Throwable) {
        0L
    }

    override fun getCount(): Int {
        return pageInfos.size
    }

    class TopPageViewHolder(val binding: ItemTopPageBinding) : RecyclerView.ViewHolder(binding.root)

    fun setData(pageInfos: List<PageInfo>) {
        this.pageInfos = pageInfos
        notifyDataSetChanged()
    }

    interface TopPagesListener {
        fun onItemClicked(pageInfo: PageInfo)
    }
}
