"""Source-only checks for card selection. Does not launch Android or use a device."""
from pathlib import Path
import sys


ROOT = Path(sys.argv[1]).resolve()
JAVA = ROOT / "app/src/main/java/io/virtualapp"


def source(path):
    return (JAVA / path).read_text(encoding="utf-8")


def body(text, signature):
    start = text.index("{", text.index(signature))
    depth = 1
    end = start + 1
    while depth:
        depth += (text[end] == "{") - (text[end] == "}")
        end += 1
    return text[start + 1:end - 1]


def check(condition, description):
    if not condition:
        raise AssertionError(description)
    print("PASS " + description)


card = source("ui/SelectionCard.java")
kit = source("ui/UiKit.java")
adapter = source("home/adapters/CloneAppListAdapter.java")
fragment = source("home/ListAppFragment.java")
editor = source("home/BuiltInIconSheet.java")
home = source("SandboxActivity.java")
select = body(card, "public void setSelected(")
cancel = body(card, "private void cancelAnimator(")
recycle = body(adapter, "public void onViewRecycled(")
filter_apps = body(adapter, "private void applyFilters(")
preview = body(home, "private final class AppearancePreview")
swatch = body(editor, "private static final class SwatchView")
import_screen = source("AppImportActivity.java")
host_adapter = body(import_screen, "private final class HostAppAdapter")
host_get_view = body(host_adapter, "public View getView(")
host_new_binding = body(host_get_view, "if (!sameBinding)")
host_holder = body(import_screen, "private static final class RowHolder")
host_filter = body(import_screen, "private void applyFilter()")

check("UiKit.squircle(fill, radiusPx)" in card and "squircleBorder" not in card
      and "setAlpha(" not in card and ".alpha(" not in card,
      "selection interpolates an opaque fill and text color, without an outline or card fade")
check(all(guard in select for guard in ("!initialized", "!animate", "!card.isAttachedToWindow()",
      "!card.isLaidOut()", "!card.isShown()", "!ValueAnimator.areAnimatorsEnabled()"))
      and select.index("!ValueAnimator.areAnimatorsEnabled()") < select.index("if (unchanged) return"),
      "new/rebound/hidden/reduced-motion states settle before the unchanged-target shortcut")
check(select.index("cancelAnimator();") < select.index("final int startFill = fill;")
      and "final int startText = text;" in select and "final float startProgress = progress;" in select
      and cancel.index("removeAllUpdateListeners()") < cancel.index("previous.cancel()")
      and cancel.index("removeAllListeners()") < cancel.index("previous.cancel()"),
      "rapid retargeting starts at current colors/glyph progress and cancellation cannot snap an old endpoint")
check("onViewDetachedFromWindow(View view) { finish(); }" in card
      and "holder.selection.reset();" in recycle and "holder.boundKey = null;" in recycle
      and "GlideApp.with(mContext).clear(holder.iconView);" in recycle
      and "onDetachedFromRecyclerView(" in adapter,
      "detach, recycling and adapter unbinding release animations and recycled app identity")
check("setSupportsChangeAnimations(false)" in fragment
      and "holder.selection.setSelected(selected, sameBinding);" in adapter
      and "holder.iconView.setAlpha(1f);" in adapter
      and "setImageResource(R.drawable.ic_check)" not in adapter
      and "measure.getLength() * progress" in adapter,
      "selection reuses the holder and animates its filled check path without dimming the app icon")
check("int position = getAdapterPosition();" in adapter
      and "position != RecyclerView.NO_POSITION" in adapter
      and "selectedKeys.add(appKey(mAppList.get(index)))" in filter_apps
      and "selectedKeys.contains(appKey(mAppList.get(i)))" in filter_apps,
      "clicks use the current row and filtering remaps visible selections by app identity")
check('selected ? "已选中" : "点击选择"' in adapter
      and "item_app_clone_count).setVisibility(View.GONE)" in adapter
      and "info.cloneCount + 1" not in adapter,
      "selection has explicit readable status and clone counts are not painted over the application icon")
check(all(state in editor for state in ("modeCards.get(i).setSelected(selected, true)",
      "patternCards.get(i).setSelected(selected, true)",
      "background.transparentCard.setSelected(selected, true)"))
      and "squircleBorder(" not in editor and "setAlpha(" not in editor,
      "mode/pattern/transparent cards use soft selection fills and disabled text remains opaque")
check("selection.getProgress()" in swatch and "canvas.scale(progress, progress, cx, cy)" in swatch
      and swatch.count("canvas.drawCircle(") == 1 and "radius +" not in swatch,
      "palette choices animate a check glyph on a soft surface without a stroked selection ring")
check("if (ui != null) ui.stopAnimations();" in body(editor, "void dismissed()")
      and "if (ui != null) ui.stopAnimations();" in body(editor, "void finish()")
      and "for (SelectionCard preview : appearancePreviews) preview.finish();" in home
      and "appearancePreviews.clear();" in body(home, "protected void onDestroy()"),
      "editor dismissal and Activity destruction explicitly cancel owned card animations")
check("CloneShortcutIcon.render(entry.icon)" in preview and "squircleBorder(" not in preview
      and "boolean numbered = showNumber && entry.userId > 0;" in preview
      and "CloneNameStore.displayName(Collections.emptyMap()" in preview
      and "preview.update(text.toString(), showNumber.isChecked(), true);" in home
      and "appearancePreviews.remove(selection);" in preview,
      "desktop/name/icon previews share the chosen icon and update opt-in name numbering without persistence")
check("bindPressScale(view, targetScale, onClick, onLongClick, false);" in kit
      and "!ValueAnimator.areAnimatorsEnabled()" in body(kit, "private static void animatePress(")
      and "bindPressScaleOpaque(" in adapter and "UiKit.bindPressScale(" not in editor,
      "target card press feedback stays opaque, settles with animations disabled and cancels on detach")
check("mRecyclerView.setAdapter(null);" in body(fragment, "public void onDestroyView()")
      and "mAdapter = null;" in body(fragment, "public void onDestroyView()")
      and "if (mAdapter == null || mRecyclerView == null || mProgressBar == null) return;"
      in body(fragment, "public void loadFinish("),
      "destroyed fragment views unbind the adapter and ignore late loading callbacks")
check("new Intent(this, AppImportActivity.class)" in home
      and "selectedPackages.contains(item.packageName)" in import_screen
      and "adapter.notifyDataSetChanged();" in import_screen
      and "holder.selection.setSelected(isSelected, sameBinding);" in host_get_view,
      "the actual home import entry and its HostAppAdapter use the shared selection transition")
check("squircleBorder(" not in host_adapter and "setAlpha(" not in host_holder
      and "setStroke(" not in host_holder and "new SelectionCard(root, name" in host_holder
      and "checkSurface.setColor(SelectionCard.blendColor(UiKit.CHIP, UiKit.ROSE, progress))" in host_holder
      and "checkIcon.setScaleX(progress);" in host_holder and "checkIcon.setScaleY(progress);" in host_holder,
      "actual import cards animate an opaque fill, name color and filled check progress without outlines")
check("item.packageName.equals(holder.boundPackage)" in host_get_view
      and "holder.selection.reset();" in host_new_binding
      and "bindAppIcon(holder.icon, item.packageName);" in host_new_binding
      and host_get_view.count("bindAppIcon(") == 1,
      "same-package rebinds preserve current colors/check progress and do not flash icon placeholders")
check("listView.setRecyclerListener(adapter::onRowRecycled);" in import_screen
      and "if (!visibleRebind) holder.selection.finish();" in host_adapter
      and "filteredApps.get(holder.boundPosition).packageName.equals(holder.boundPackage)" in host_adapter
      and "adapter.finishHiddenRows();" in import_screen
      and "listView.indexOfChild(holder.root) < 0" in host_adapter
      and "new WeakHashMap<RowHolder, Boolean>()" in host_adapter,
      "ListView distinguishes a visible same-package rebind from hidden recycling and weakly owns row animations")
check(host_filter.index("adapter.finishAnimations();") < host_filter.index("filteredApps.clear();")
      and "if (adapter != null) adapter.finishAnimations();"
      in body(import_screen, "protected void onStop()")
      and "if (adapter != null) adapter.finishAnimations();"
      in body(import_screen, "protected void onDestroy()")
      and "listView.setAdapter(null);" in body(import_screen, "protected void onDestroy()")
      and "if (importing && adapter != null) adapter.finishAnimations();"
      in body(import_screen, "private void updateConfirmBar()"),
      "actual import filtering, progress coverage, backgrounding and destruction cancel card animations")
check("selectedPackages.clear(" not in host_filter
      and 'isSelected ? "已选中" : "点击选择"' in host_get_view
      and 'holder.badge.setText("已添加")' in host_get_view
      and "holder.root.setContentDescription(" in host_get_view,
      "actual import keeps existing package selections and imported badges with explicit readable selection status")
print("19 card state source checks passed (original 13 unchanged); no device/UI execution performed")
