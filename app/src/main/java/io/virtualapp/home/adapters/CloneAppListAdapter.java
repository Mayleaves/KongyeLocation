package io.virtualapp.home.adapters;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.support.annotation.Nullable;
import android.support.v7.widget.RecyclerView;
import android.support.v7.widget.StaggeredGridLayoutManager;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import io.virtualapp.R;
import io.virtualapp.abs.ui.VUiKit;
import io.virtualapp.glide.GlideApp;
import io.virtualapp.glide.GlideUtils;
import io.virtualapp.home.models.AppInfo;
import io.virtualapp.ui.SelectionCard;
import io.virtualapp.ui.UiKit;
import io.virtualapp.widgets.DragSelectRecyclerViewAdapter;

/**
 * @author Lody
 */
public class CloneAppListAdapter extends DragSelectRecyclerViewAdapter<CloneAppListAdapter.ViewHolder> {

    private static final int TYPE_FOOTER = -2;
    private final View mFooterView;
    private LayoutInflater mInflater;
    private List<AppInfo> mAppList;
    private List<AppInfo> mFullList;
    private ItemEventListener mItemEventListener;
    private String mCurrentQuery = "";

    private Context mContext;
    private File mFrom;


    public CloneAppListAdapter(Context context, @Nullable File from) {
        mContext = context;
        mFrom = from;
        this.mInflater = LayoutInflater.from(context);
        mFooterView = new View(context);
        StaggeredGridLayoutManager.LayoutParams params = new StaggeredGridLayoutManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, VUiKit.dpToPx(context, 60)
        );
        params.setFullSpan(true);
        mFooterView.setLayoutParams(params);

    }

    public void setOnItemClickListener(ItemEventListener mItemEventListener) {
        this.mItemEventListener = mItemEventListener;
    }

    public List<AppInfo> getList() {
        return mAppList;
    }

    public void setList(List<AppInfo> models) {
        this.mFullList = models;
        applyFilters();
    }

    /**
     * Filter displayed apps by name or package name.
     */
    public void filter(String query) {
        mCurrentQuery = query;
        applyFilters();
    }

    private void applyFilters() {
        if (mFullList == null) return;
        Set<String> selectedKeys = new HashSet<>();
        for (int index : getSelectedIndices()) {
            if (mAppList != null && index >= 0 && index < mAppList.size()) {
                selectedKeys.add(appKey(mAppList.get(index)));
            }
        }
        String query = mCurrentQuery;
        String lower = (query != null && !query.trim().isEmpty()) ? query.trim().toLowerCase(Locale.US) : null;
        mAppList = new ArrayList<>();
        for (AppInfo info : mFullList) {
            if (lower != null) {
                boolean nameMatch = info.name != null && info.name.toString().toLowerCase(Locale.US).contains(lower);
                boolean pkgMatch = info.packageName != null && info.packageName.toLowerCase(Locale.US).contains(lower);
                if (!nameMatch && !pkgMatch) continue;
            }
            mAppList.add(info);
        }
        // Selection belongs to an app, not its former row number. Hidden rows are deselected.
        clearSelected();
        for (int i = 0; i < mAppList.size(); i++) {
            if (selectedKeys.contains(appKey(mAppList.get(i)))) setSelected(i, true);
        }
    }

    private static String appKey(AppInfo info) {
        return info.packageName + "\n" + info.path;
    }

    @Override
    public ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
        if (viewType == TYPE_FOOTER) {
            return new ViewHolder(mFooterView);
        }
        View card = mInflater.inflate(R.layout.item_clone_app, parent, false);
        StaggeredGridLayoutManager.LayoutParams params = new StaggeredGridLayoutManager.LayoutParams(-1, -2);
        params.setMargins(UiKit.dp(mContext, 16), UiKit.dp(mContext, 4),
                UiKit.dp(mContext, 16), UiKit.dp(mContext, 4));
        card.setLayoutParams(params);
        return new ViewHolder(card);
    }

    @Override
    public void onBindViewHolder(ViewHolder holder, int position) {
        if (getItemViewType(position) == TYPE_FOOTER) {
            return;
        }
        super.onBindViewHolder(holder, position);
        AppInfo info = mAppList.get(position);
        String key = appKey(info);
        boolean sameBinding = key.equals(holder.boundKey);
        if (!sameBinding) {
            holder.selection.reset();
            // Selection-only notifications must not flash Glide's placeholder over the app icon.
            if (mFrom == null) {
                GlideUtils.loadInstalledPackageIcon(mContext, info.packageName, holder.iconView, android.R.drawable.sym_def_app_icon);
            } else {
                GlideUtils.loadPackageIconFromApkFile(mContext, info.path, holder.iconView, android.R.drawable.sym_def_app_icon);
            }
        }
        holder.boundKey = key;
        holder.iconView.setAlpha(1f);
        holder.nameView.setText(info.name == null ? info.packageName : info.name);
        boolean selected = isIndexSelected(position);
        String status = selected ? "已选中" : "点击选择";
        if (info.version != null) status += " · " + info.version;
        if (info.splitApk) status += " [S]";
        if (info.cloneCount > 0) status += " · 已有 " + info.cloneCount + " 个分身";
        holder.statusView.setText(status);
        holder.itemView.setContentDescription(holder.nameView.getText() + "，" + status);
        holder.selection.setSelected(selected, sameBinding);
    }

    @Override
    public void onViewDetachedFromWindow(ViewHolder holder) {
        holder.stopAnimations();
        super.onViewDetachedFromWindow(holder);
    }

    @Override
    public void onViewRecycled(ViewHolder holder) {
        holder.stopAnimations();
        if (holder.selection != null) {
            holder.selection.reset();
            holder.boundKey = null;
            GlideApp.with(mContext).clear(holder.iconView);
        }
        super.onViewRecycled(holder);
    }

    @Override
    public void onDetachedFromRecyclerView(RecyclerView recyclerView) {
        for (int i = 0; i < recyclerView.getChildCount(); i++) {
            RecyclerView.ViewHolder holder = recyclerView.getChildViewHolder(recyclerView.getChildAt(i));
            if (holder instanceof ViewHolder) ((ViewHolder) holder).stopAnimations();
        }
        super.onDetachedFromRecyclerView(recyclerView);
    }

    @Override
    protected boolean isIndexSelectable(int index) {
        return mAppList != null && index >= 0 && index < mAppList.size()
                && mItemEventListener != null && mItemEventListener.isSelectable(index);
    }

    @Override
    public int getItemCount() {
        return mAppList == null ? 1 : mAppList.size() + 1;
    }

    @Override
    public int getItemViewType(int position) {
        if (position == getItemCount() - 1) {
            return TYPE_FOOTER;
        }
        return super.getItemViewType(position);
    }

    public AppInfo getItem(int index) {
        return mAppList.get(index);
    }

    public interface ItemEventListener {

        void onItemClick(AppInfo appData, int position);

        boolean isSelectable(int position);
    }

    class ViewHolder extends RecyclerView.ViewHolder {
        private ImageView iconView;
        private TextView nameView;
        private TextView statusView;
        private SelectionCard selection;
        private String boundKey;

        ViewHolder(View itemView) {
            super(itemView);
            if (itemView != mFooterView) {
                iconView = (ImageView) itemView.findViewById(R.id.item_app_icon);
                nameView = (TextView) itemView.findViewById(R.id.item_app_name);
                statusView = new TextView(mContext);
                statusView.setTextSize(12f);
                statusView.setSingleLine(true);
                statusView.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(-1, -2);
                statusLp.topMargin = UiKit.dp(mContext, 3);
                ((LinearLayout) nameView.getParent()).addView(statusView, statusLp);
                // Counts are list metadata, not a number added to the chosen application icon.
                itemView.findViewById(R.id.item_app_clone_count).setVisibility(View.GONE);
                ImageView checked = (ImageView) itemView.findViewById(R.id.item_app_checked);
                SelectionMark mark = new SelectionMark();
                checked.setImageDrawable(mark);
                checked.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                selection = new SelectionCard(itemView, nameView, UiKit.dp(mContext, 14), progress -> {
                    mark.setProgress(progress);
                    iconView.setScaleX(1f + 0.035f * progress);
                    iconView.setScaleY(1f + 0.035f * progress);
                    statusView.setTextColor(SelectionCard.blendColor(UiKit.TEXT_2, UiKit.ROSE_DARK, progress));
                });
                UiKit.bindPressScaleOpaque(itemView, 0.98f, () -> {
                    int position = getAdapterPosition();
                    if (position != RecyclerView.NO_POSITION && mAppList != null
                            && position < mAppList.size() && mItemEventListener != null) {
                        mItemEventListener.onItemClick(mAppList.get(position), position);
                    }
                }, null);
            }
        }

        void stopAnimations() {
            if (selection == null) return;
            selection.finish();
            itemView.animate().cancel();
            itemView.setScaleX(1f);
            itemView.setScaleY(1f);
            itemView.setAlpha(1f);
            iconView.animate().cancel();
        }
    }

    /** A filled status glyph reveals its check path; no outline or ImageView crossfade. */
    private static final class SelectionMark extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path check = new Path();
        private final Path visibleCheck = new Path();
        private final PathMeasure measure;
        private float progress;

        SelectionMark() {
            check.moveTo(5.2f, 12.5f);
            check.lineTo(10f, 17.2f);
            check.lineTo(19f, 7.2f);
            measure = new PathMeasure(check, false);
        }

        void setProgress(float progress) {
            this.progress = progress;
            invalidateSelf();
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            float scale = Math.min(bounds.width(), bounds.height()) / 24f;
            int save = canvas.save();
            canvas.translate(bounds.exactCenterX() - 12f * scale, bounds.exactCenterY() - 12f * scale);
            canvas.scale(scale, scale);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(SelectionCard.blendColor(UiKit.CHIP, UiKit.ROSE, progress));
            canvas.drawCircle(12f, 12f, 10f, paint);
            if (progress > 0f) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(0xFFFFFFFF);
                paint.setStrokeWidth(2.4f);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                visibleCheck.reset();
                measure.getSegment(0f, measure.getLength() * progress, visibleCheck, true);
                canvas.drawPath(visibleCheck, paint);
            }
            canvas.restoreToCount(save);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
