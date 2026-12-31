package cn.cangguang.album;

import android.view.*;
import android.widget.*;
import java.util.*;

import static cn.cangguang.album.MainActivity.*;

/** The selection follows the album, while select-all acts on the visible category. */
final class SelectionBar {
    private final LinearLayout normal, header, actions;
    private final TextView summary, count, selectAll, remove, export, enter;
    private final CharSequence originalSummary;
    private final GridView grid;
    private final View importButton;
    private final Set<Media> selected;
    private final List<Media> shown;
    private boolean active;

    SelectionBar(MainActivity host,LinearLayout main,LinearLayout normal,TextView summary,
                 TextView enter,GridView grid,View importButton,Set<Media> selected,List<Media> shown) {
        this.normal=normal;
        this.summary=summary;
        this.originalSummary=summary.getText();
        this.enter=enter;
        this.grid=grid;
        this.importButton=importButton;
        this.selected=selected;
        this.shown=shown;
        header=host.box(true);
        main.addView(header,0,new LinearLayout.LayoutParams(F,host.dp(52)));
        host.add(header,host.action("取消",false,this::cancel),W,host.dp(44),0,0);
        count=host.add(header,host.text("",19,FG,true),0,W,0,1);
        count.setGravity(Gravity.CENTER);
        count.setMaxLines(1);
        count.setAutoSizeTextTypeUniformWithConfiguration(12,19,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        count.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        selectAll=host.add(header,host.action("全选",false,this::toggleAll),W,host.dp(44),0,0);
        header.setVisibility(View.GONE);

        actions=host.add(main,host.box(true),F,host.dp(52),12,0);
        remove=host.add(actions,host.action("删除",false,()->{
            if(active && !selected.isEmpty()) {
                host.savePosition(grid);
                host.confirmDelete(new ArrayList<>(selected));
            }
        }),0,F,0,1);
        remove.setTextColor(DANGER);
        host.add(actions,new View(host),host.dp(10),1,0,0);
        export=host.add(actions,host.action("导回手机相册",true,()->{
            if(active && !selected.isEmpty()) {
                host.savePosition(grid);
                host.confirmExport(new ArrayList<>(selected));
            }
        }),0,F,0,2);
        actions.setVisibility(View.GONE);
        enter.setOnClickListener(v->begin());
        enter.setVisibility(View.VISIBLE);
    }

    boolean active() {return active;}
    private void begin() {
        active=true;
        normal.setVisibility(View.GONE);
        enter.setVisibility(View.GONE);
        importButton.setVisibility(View.GONE);
        header.setVisibility(View.VISIBLE);
        actions.setVisibility(View.VISIBLE);
        refresh();
    }
    void cancel() {
        active=false;
        selected.clear();
        normal.setVisibility(View.VISIBLE);
        enter.setVisibility(View.VISIBLE);
        importButton.setVisibility(View.VISIBLE);
        header.setVisibility(View.GONE);
        actions.setVisibility(View.GONE);
        summary.setText(originalSummary);
        rebind();
    }
    void toggle(Media media) {
        if(!selected.remove(media)) selected.add(media);
        if(active) refresh();
        else begin();
    }
    private void toggleAll() {
        if(selected.containsAll(shown)) {
            for(Media m:shown) selected.remove(m);
        } else selected.addAll(shown);
        refresh();
    }
    private void rebind() {
        ((BaseAdapter)grid.getAdapter()).notifyDataSetChanged();
    }
    private void enable(View button,boolean enabled) {
        button.setEnabled(enabled);
        button.setAlpha(enabled?1f:.42f);
    }
    void refresh() {
        if(!active)return;
        int n=selected.size();
        count.setText("已选 "+n+" 项");
        int local=0;
        for(Media m:shown) if(selected.contains(m)) local++;
        int other=n-local;
        summary.setText(n==0?"点选照片或视频，可跨分类选择":
                MainActivity.describe(selected)+(other==0?"":"  ·  其他分类已选 "+other+" 项"));
        selectAll.setText(!shown.isEmpty() && local==shown.size()?"取消全选":"全选");
        enable(selectAll,!shown.isEmpty());
        enable(remove,n>0);
        enable(export,n>0);
        rebind();
    }
}
