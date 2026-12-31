package cn.cangguang.album;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.text.*;
import android.util.Base64;
import android.util.LruCache;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainActivity extends Activity {
    static final int BG=0xff101011, PANEL=0xff242426, FG=0xfff5f8f9, MUTED=0xffa5a5ab,
            ACCENT=0xff78afff, DANGER=0xffff7575, F=-1, W=-2;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final ExecutorService thumbs=Executors.newFixedThreadPool(2);
    private final LruCache<String,Bitmap> cache=new LruCache<String,Bitmap>(20*1024*1024) {
        protected int sizeOf(String k,Bitmap b) { return b.getByteCount(); }
    };
    private final LruCache<String,Bitmap> covers=new LruCache<String,Bitmap>(25*1024*1024) {
        protected int sizeOf(String k,Bitmap b) { return b.getByteCount(); }
    };
    private SharedPreferences settings;
    private byte[] key;
    private volatile int page;
    private boolean busy, inPicker, viewing, changing;
    private FrameLayout root;
    private AlertDialog dialog;
    private VideoPlayer video;
    boolean viewerMuted;
    private SelectionBar selection;
    private final Map<String,Integer> positions=new HashMap<>();
    private Insets normalInsets=Insets.NONE;
    private File vault;
    private int albumTab, savedPosition;
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        public void onReceive(Context ctx,Intent i) { lock(); }
    };

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setDecorFitsSystemWindows(false);
        root=new FrameLayout(this);
        root.setBackgroundColor(BG);
        root.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        root.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        root.setOnApplyWindowInsetsListener((v,i)->{
            normalInsets=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
            if (video!=null) video.applyInsets(i);
            else applyNormalInsets();
            return WindowInsets.CONSUMED;
        });
        setContentView(root);
        settings=getSharedPreferences("settings",MODE_PRIVATE);
        vault=getDir("vault",MODE_PRIVATE);
        for (File f : files()) if (f.getName().endsWith(".part")) f.delete();
        registerReceiver(screen,new IntentFilter(Intent.ACTION_SCREEN_OFF));
        lock();
    }
    void applyNormalInsets() {
        root.setPadding(normalInsets.left,normalInsets.top,normalInsets.right,normalInsets.bottom);
    }
    protected void onPause() {
        if(video!=null) video.pause();
        super.onPause();
    }
    File[] files() {
        File[] list=vault.listFiles();
        return list==null ? new File[0] : list;
    }
    protected void onStop() {
        super.onStop();
        lock();
    }
    protected void onDestroy() {
        unregisterReceiver(screen);
        io.shutdownNow();
        thumbs.shutdownNow();
        super.onDestroy();
    }
    public void onBackPressed() {
        if (selection!=null && selection.active()) { selection.cancel(); return; }
        if (video!=null && video.back()) return;
        if (busy) { toast("正在处理，请稍候"); return; }
        if (viewing || inPicker || changing) album();
        else if (key!=null) lock();
        else finish();
    }
    void toast(String message) { Toast.makeText(this,message,Toast.LENGTH_LONG).show(); }
    int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    GradientDrawable panel(int color,int r) {
        GradientDrawable g=new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(r)); return g;
    }
    LinearLayout box(boolean horizontal) {
        LinearLayout v=new LinearLayout(this);
        v.setOrientation(horizontal?0:1);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }
    <T extends View> T add(LinearLayout parent,T v,int width,int height,int gap,float weight) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(width,height,weight);
        p.topMargin=dp(gap); parent.addView(v,p); return v;
    }
    TextView text(String label,int size,int color,boolean bold) {
        TextView v=new TextView(this);
        v.setText(label); v.setTextSize(size); v.setTextColor(color);
        v.setGravity(Gravity.CENTER_VERTICAL);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setLineSpacing(dp(3),1);
        return v;
    }
    TextView label(LinearLayout parent,String title,int size,int color,int gap) {
        return add(parent,text(title,size,color,size>=20),F,W,gap,0);
    }
    TextView action(String label,boolean primary,Runnable click) {
        TextView v=text(label,primary?16:14,primary?FG:ACCENT,false);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(12),0,dp(12),0);
        v.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x36ffffff),
                    panel(primary?PANEL:Color.TRANSPARENT,9),null));
        v.setOnClickListener(x->click.run());
        return v;
    }
    LinearLayout page(boolean scroll) {
        page++;
        selection=null;
        if(dialog!=null) { dialog.dismiss(); dialog=null; }
        releaseVideo();
        if (getCurrentFocus()!=null) getSystemService(InputMethodManager.class)
                .hideSoftInputFromWindow(root.getWindowToken(),0);
        root.removeAllViews();
        inPicker=viewing=changing=busy=false;
        root.setKeepScreenOn(false);
        LinearLayout main=box(false);
        main.setGravity(Gravity.TOP);
        int side=dp(scroll?26:16);
        main.setPadding(side,dp(scroll?24:12),side,dp(16));
        if(scroll) {
            ScrollView s=new ScrollView(this);
            s.setFillViewport(true);
            main.setGravity(Gravity.CENTER_VERTICAL);
            s.addView(main,new FrameLayout.LayoutParams(F,W));
            root.addView(s);
        } else root.addView(main);
        return main;
    }
    void confirm(String title,String message,String no,String yes,Runnable accept) {
        if (dialog!=null) dialog.dismiss();
        int token=page;
        dialog=new AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setNegativeButton(no,null).setPositiveButton(yes,(d,w)->{
                    if(token==page && key!=null) accept.run();
                }).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
    }
    void lock() {
        if (key!=null) Arrays.fill(key,(byte)0);
        key=null;
        cache.evictAll();
        albumTab=savedPosition=0;
        password(false);
        covers.evictAll();
        positions.clear();
        viewerMuted=false;
    }
    EditText field(LinearLayout main,String hint) {
        EditText e=new EditText(this);
        e.setHint(hint); e.setHintTextColor(MUTED); e.setTextColor(FG); e.setTextSize(16);
        e.setSingleLine(true);
        e.setSaveEnabled(false);
        e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING|EditorInfo.IME_ACTION_NEXT);
        e.setBackground(panel(PANEL,9)); e.setPadding(dp(18),0,dp(12),0);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(128)});
        return add(main,e,F,dp(56),12,0);
    }
    char[] passwordOf(EditText e) {
        char[] chars=new char[e.length()];
        e.getText().getChars(0,chars.length,chars,0);
        return chars;
    }
    void password(boolean change) {
        LinearLayout main=page(true);
        changing=change;
        boolean create=!settings.contains("secret");
        PlayerIcon lock=add(main,new PlayerIcon(this,PlayerIcon.LOCK,""),F,dp(42),0,0);
        lock.setClickable(false);
        lock.setFocusable(false);
        label(main,change?"修改密码":create?"设置相册密码":"输入相册密码",22,FG,6).setGravity(Gravity.CENTER);
        add(main,new View(this),1,dp(14),0,0);
        EditText first=field(main,create?"密码（至少 6 位）":change?"原密码":"相册密码");
        EditText next=change?field(main,"新密码，至少 6 位"):first;
        EditText repeat=create||change?field(main,"再次输入密码"):null;
        TextView msg=label(main,"",14,DANGER,6);
        msg.setVisibility(View.GONE);
        TextView submit=action(change?"保存":create?"确定":"解锁",true,()->{});
        add(main,submit,F,dp(54),18,0);
        if (change) add(main,action("取消",false,this::album),F,dp(44),10,0);
        if(create || change) label(main,"忘记密码、卸载应用或清除数据后，文件无法找回。",13,MUTED,18);
        int token=page;
        submit.setOnClickListener(v->{
            if (busy) return;
            msg.setVisibility(View.VISIBLE);
            long delay=settings.getLong("wait",0)-System.currentTimeMillis();
            if (delay>0 && delay<=30000) {msg.setText("请在 "+((delay+999)/1000)+" 秒后重试");return;}
            if (repeat!=null) {
                if(next.length()<6 || next.getText().toString().trim().length()<6) {
                    msg.setText("请使用至少 6 位密码，建议混合字母和数字"); return;
                }
                if(!TextUtils.equals(next.getText(),repeat.getText())) {msg.setText("两次输入的密码不一致");return;}
            } else if(first.length()==0) {msg.setText("请输入密码");return;}
            char[] old=passwordOf(first), pass=passwordOf(next);
            busy=true;
            msg.setVisibility(View.GONE);
            String caption=submit.getText().toString();
            submit.setText("请稍候…");
            io.execute(()->{
                byte[] opened=null;
                try {
                    opened=create?Vault.master():Vault.unwrap(old,Base64.decode(settings.getString("secret",""),Base64.NO_WRAP));
                    SharedPreferences.Editor editor=settings.edit().remove("wrong").remove("wait");
                    if (create||change) editor.putString("secret",Base64.encodeToString(Vault.wrap(pass,opened),Base64.NO_WRAP));
                    if (token!=page || !editor.commit()) throw new IOException();
                    byte[] result=opened;
                    runOnUiThread(()->{
                        if(page!=token) {Arrays.fill(result,(byte)0);return;}
                        if (key!=null) Arrays.fill(key,(byte)0);
                        key=result;
                        album();
                        if(change) toast("密码已修改");
                    });
                } catch(Exception ex) {
                    if (opened!=null) Arrays.fill(opened,(byte)0);
                    boolean failed=!create && opened==null;
                    runOnUiThread(()->{
                        if(token!=page)return;
                        busy=false;
                        submit.setText(caption);
                        msg.setVisibility(View.VISIBLE);
                        int count=settings.getInt("wrong",0)+1;
                        if(failed) {
                            settings.edit().putInt("wrong",count).putLong("wait",count>=5?System.currentTimeMillis()+30000:0).apply();
                            first.setText("");
                        }
                        msg.setText(failed?(count>=5?"密码错误，请 30 秒后再试":"密码错误，请重新输入"):"保存失败，请检查存储空间");
                    });
                } finally { Arrays.fill(old,'\0'); Arrays.fill(pass,'\0'); }
            });
        });
        EditText end=repeat==null?first:repeat;
        end.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING|EditorInfo.IME_ACTION_DONE);
        end.setOnEditorActionListener((v,a,e)->{submit.performClick();return true;});
    }

    void album() {
        if (key==null) { lock(); return; }
        LinearLayout main=page(false);
        LinearLayout row=add(main,box(true),F,dp(52),0,0);
        add(row,text("私密相册",23,FG,true),0,W,0,1);
        add(row,action("改密码",false,()->password(true)),W,dp(40),0,0);
        add(row,new View(this),dp(8),1,0,0);
        add(row,action("上锁",false,this::lock),W,dp(40),0,0);
        LinearLayout info=add(main,box(true),F,dp(36),2,0);
        TextView hint=add(info,text("正在读取…",14,MUTED,false),0,W,0,1);
        hint.setAutoSizeTextTypeUniformWithConfiguration(11,14,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        TextView enter=add(info,text("选择",14,ACCENT,true),W,F,0,0);
        enter.setPadding(dp(10),0,dp(4),0);
        enter.setContentDescription("进入多选模式");
        enter.setVisibility(View.GONE);
        int token=page;
        byte[] session=key;
        io.execute(()->{
            File[] files=files();
            Arrays.sort(files,(a,b)->Long.compare(b.lastModified(),a.lastModified()));
            List<Media> items=new ArrayList<>();
            int unreadable=0;
            for (File f:files) {
                if (token!=page) return;
                if (f.getName().endsWith(".vault")) {
                    try { items.add(Media.load(f,session)); }
                    catch(IOException e) { unreadable++; }
                }
            }
            int errors=unreadable;
            runOnUiThread(()->{
                if(token!=page) return;
                hint.setText("共 "+items.size()+" 项"+(errors>0?"  ·  "+errors+" 项无法读取":""));
                if(items.isEmpty()) {
                    LinearLayout empty=add(main,box(false),F,0,0,1);
                    label(empty,"暂无照片和视频",16,MUTED,0).setGravity(Gravity.CENTER);
                    TextView addFiles=add(empty,action("导入照片和视频",false,this::choose),W,dp(48),4,0);
                    ((LinearLayout.LayoutParams)addFiles.getLayoutParams()).gravity=Gravity.CENTER_HORIZONTAL;
                } else grid(main,items,row,hint,enter);
            });
        });
    }

    String[] permissions() {
        if (Build.VERSION.SDK_INT<33) return new String[]{"android.permission.READ_EXTERNAL_STORAGE"};
        if (Build.VERSION.SDK_INT==33) return new String[]{"android.permission.READ_MEDIA_IMAGES","android.permission.READ_MEDIA_VIDEO"};
        return new String[]{"android.permission.READ_MEDIA_IMAGES","android.permission.READ_MEDIA_VIDEO","android.permission.READ_MEDIA_VISUAL_USER_SELECTED"};
    }
    boolean allowed() {
        for(String p:permissions()) if(checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED) return true;
        return false;
    }
    void choose() {
        if (allowed()) picker();
        else requestPermissions(permissions(),8);
    }
    public void onRequestPermissionsResult(int request,String[] names,int[] grant) {
        super.onRequestPermissionsResult(request,names,grant);
        if (request!=8 || key==null) return;
        if (allowed()) picker();
        else confirm("需要相册访问权限","请在系统设置中允许访问要导入的照片或视频。应用不会联网。","取消","去设置",
                ()->startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName()))));
    }
    void picker() {
        LinearLayout main=page(false);
        inPicker=true;
        LinearLayout row=add(main,box(true),F,dp(52),0,0);
        add(row,action("返回",false,this::album),W,dp(40),0,0);
        add(row,text("  手机相册",22,FG,true),0,W,0,1);
        if (Build.VERSION.SDK_INT>=33 &&
                (checkSelfPermission(permissions()[0])!=0 || checkSelfPermission(permissions()[1])!=0))
            add(row,action("授权更多",false,()->requestPermissions(permissions(),8)),W,dp(40),0,0);
        TextView hint=label(main,"正在载入…",14,MUTED,6);
        int token=page;
        io.execute(()->{
            try {
                List<Media> items=Media.phone(getContentResolver());
                runOnUiThread(()->{
                    if(token!=page) return;
                    hint.setText(items.isEmpty()?"没有可读取的照片或视频，请检查相册权限。":"点选要导入的项目，可多选");
                    grid(main,items,null,null,null);
                });
            } catch(Exception ex) {runOnUiThread(()->{if(token==page)hint.setText("读取失败，请检查相册权限");});}
        });
    }

    void savePosition(GridView grid) {
        savedPosition=Math.max(0,grid.getFirstVisiblePosition());
    }
    void grid(LinearLayout main,List<Media> all,LinearLayout row,TextView summary,TextView enter) {
        boolean picking=row==null;
        LinearLayout tabs=add(main,box(true),F,dp(44),0,0);
        GridView grid=add(main,new GridView(this),F,0,5,1);
        LinearLayout.LayoutParams gridParams=(LinearLayout.LayoutParams)grid.getLayoutParams();
        main.setClipToPadding(false);
        gridParams.leftMargin=gridParams.rightMargin=-dp(14);
        grid.setColumnWidth(dp(96));
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(dp(2));
        grid.setVerticalSpacing(dp(2));
        grid.setSelector(new ColorDrawable(Color.TRANSPARENT));
        Set<Media> selected=new LinkedHashSet<>();
        TextView button=add(main,action(picking?"选择要导入的项目":"＋  导入",picking,()->{
            if(!picking) choose();
            else if(!selected.isEmpty()) transfer(new ArrayList<>(selected));
        }),F,dp(52),12,0);
        ArrayList<Media> shown=new ArrayList<>();
        final SelectionBar batch=picking?null:new SelectionBar(this,main,row,summary,enter,grid,button,selected,shown);
        selection=batch;
        int token=page;
        byte[] session=key;
        BaseAdapter adapter=new BaseAdapter(){
            // A relayout, tab switch or selection change can rebind the same tile
            // during decoding. Share that job and only update its current targets.
            final Map<Media,Set<FrameLayout>> pending=new HashMap<>();
            void bindPreview(FrameLayout cell,Media item,Bitmap bm,boolean failed) {
                ImageView image=(ImageView)cell.getChildAt(0);
                image.setImageBitmap(bm);
                TextView badge=(TextView)cell.getChildAt(1);
                badge.setVisibility(item.video()||failed?View.VISIBLE:View.GONE);
                badge.setText(item.video()?item.videoTime(bm):"图片");
                badge.getCompoundDrawables()[0].setAlpha(item.video()?255:0);
                cell.setContentDescription(item.video()?item.name+"  "+badge.getText():item.name);
            }
            void requestPreview(Media item,FrameLayout cell) {
                Set<FrameLayout> waiting=pending.get(item);
                if(waiting!=null) { waiting.add(cell); return; }
                Set<FrameLayout> targets=ConcurrentHashMap.newKeySet();
                targets.add(cell);
                pending.put(item,targets);
                thumbs.execute(()->{
                    if(token!=page)return;
                    Bitmap loaded=null;
                    boolean skipped=targets.isEmpty();
                    if(!skipped) {
                        try {loaded=item.thumbnail(getContentResolver(),session);} catch(Exception ignored){}
                    }
                    Bitmap result=loaded;
                    runOnUiThread(()->{
                        pending.remove(item);
                        if(token!=page)return;
                        if(result!=null) cache.put(item.id(),result);
                        for(FrameLayout tile:targets) {
                            if(skipped) requestPreview(item,tile);
                            else bindPreview(tile,item,result,result==null);
                        }
                    });
                });
            }
            public int getCount(){return shown.size();}
            public Object getItem(int i){return shown.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View old,ViewGroup parent) {
                Media item=shown.get(i);
                FrameLayout cell=(FrameLayout)old;
                if(cell==null) {
                    cell=new FrameLayout(MainActivity.this) {
                        protected void onMeasure(int width,int height) {super.onMeasure(width,width);}
                    };
                    cell.setLayoutParams(new AbsListView.LayoutParams(F,W));
                    cell.setClipToOutline(true); cell.setBackground(panel(PANEL,1));
                    ImageView image=new ImageView(MainActivity.this);
                    image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    cell.addView(image);
                    TextView icon=text("",12,Color.WHITE,true);
                    icon.setGravity(Gravity.CENTER);
                    icon.setSingleLine(true);
                    icon.setHorizontallyScrolling(false);
                    icon.setIncludeFontPadding(false);
                    icon.setAutoSizeTextTypeUniformWithConfiguration(9,12,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
                    icon.setBackground(panel(0x88000000,4));
                    icon.setPadding(dp(6),0,dp(6),0);
                    Path triangle=new Path();
                    triangle.moveTo(0,0); triangle.lineTo(8,5); triangle.lineTo(0,10); triangle.close();
                    ShapeDrawable glyph=new ShapeDrawable(new android.graphics.drawable.shapes.PathShape(triangle,8,10));
                    glyph.getPaint().setColor(Color.WHITE);
                    glyph.getPaint().setAntiAlias(true);
                    glyph.setBounds(0,0,dp(8),dp(10));
                    icon.setCompoundDrawables(glyph,null,null,null);
                    icon.setCompoundDrawablePadding(dp(4));
                    FrameLayout.LayoutParams bottom=new FrameLayout.LayoutParams(W,dp(22),Gravity.BOTTOM|Gravity.LEFT);
                    bottom.setMargins(dp(5),0,dp(5),dp(5));
                    cell.addView(icon,bottom);
                    TextView mark=text("",15,FG,true);
                    mark.setGravity(Gravity.CENTER);
                    FrameLayout.LayoutParams top=new FrameLayout.LayoutParams(dp(25),dp(25),Gravity.TOP|Gravity.RIGHT);
                    top.setMargins(0,dp(6),dp(6),0);
                    cell.addView(mark,top);
                }
                Set<FrameLayout> previous=pending.get(cell.getTag());
                if(previous!=null && cell.getTag()!=item) previous.remove(cell);
                cell.setTag(item);
                boolean checked=selected.contains(item);
                TextView mark=(TextView)cell.getChildAt(2);
                boolean selecting=picking || batch.active();
                mark.setVisibility(selecting?View.VISIBLE:View.GONE);
                cell.setStateDescription(selecting?(checked?"已选中":"未选中"):null);
                if(checked) {
                    GradientDrawable border=panel(Color.TRANSPARENT,1);
                    border.setStroke(dp(3),ACCENT);
                    cell.setForeground(border);
                } else cell.setForeground(null);
                GradientDrawable circle=panel(checked?ACCENT:0x66000000,30);
                circle.setStroke(dp(2),checked?ACCENT:FG);
                mark.setBackground(circle); mark.setText(checked?"✓":""); mark.setTextColor(BG);
                ImageView image=(ImageView)cell.getChildAt(0);
                image.setAlpha(checked?.55f:1f);
                Bitmap bm=cache.get(item.id());
                bindPreview(cell,item,bm,false);
                if(bm==null) requestPreview(item,cell);
                return cell;
            }
        };
        grid.setAdapter(adapter);
        if(batch!=null) grid.setOnItemLongClickListener((p,v,i,id)->{
            if(token==page && i>=0 && i<shown.size()) batch.toggle(shown.get(i));
            // Consume the release as well, so a video never starts on a long press.
            return true;
        });
        grid.setOnItemClickListener((p,v,i,id)->{
            if(token!=page || i<0 || i>=shown.size()) return;
            Media item=shown.get(i);
            if(picking) {
                if(!selected.remove(item)) selected.add(item);
                adapter.notifyDataSetChanged();
                button.setText(selected.isEmpty()?"选择要导入的项目":"加密导入  ·  "+selected.size()+" 项");
            } else if(batch.active()) {
                batch.toggle(item);
            } else {
                savePosition(grid);
                view(item,shown);
            }
        });
        String[] names={"全部","照片","视频"};
        for(int i=0;i<3;i++) {
            int index=i;
            TextView tab=action(names[i],false,()->{
                if (!picking) albumTab=index;
                for(int j=0;j<3;j++) {
                    TextView t=(TextView)tabs.getChildAt(j);
                    t.setBackground(null);
                    GradientDrawable line=panel(FG,2);
                    line.setBounds(0,0,dp(20),dp(2));
                    t.setCompoundDrawables(null,null,null,line);
                    t.setCompoundDrawablePadding(dp(6));
                    t.setPadding(0,dp(8),0,0);
                    line.setAlpha(index==j?255:0);
                    t.setTextColor(index==j?FG:MUTED);
                    t.setTextSize(16);
                    t.setTypeface(index==j?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
                }
                shown.clear();
                for(Media m:all) if(index==0 || (index==2)==m.video()) shown.add(m);
                if(batch!=null && batch.active()) batch.refresh();
                else adapter.notifyDataSetChanged();
                grid.setSelection(0);
            });
            add(tabs,tab,0,F,0,1);
        }
        tabs.getChildAt(picking?0:albumTab).performClick();
        if(!picking) grid.setSelection(Math.max(0,Math.min(savedPosition,shown.size()-1)));
    }

    ProgressBar progress(LinearLayout main,String title) {
        busy=true;
        root.setKeepScreenOn(true);
        label(main,title,24,FG,4);
        label(main,"请保持应用在前台，离开将中断当前操作",14,MUTED,12);
        ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        return add(main,bar,F,dp(16),24,0);
    }
    Vault.Progress report(int token,ProgressBar bar,long total) {
        return new Vault.Progress(){
            int last=-1;
            public void update(long bytes) throws IOException {
                if (token!=page) throw new InterruptedIOException();
                int now=(int)(100*bytes/total);
                if (now!=last) {
                    last=now;
                    runOnUiThread(()->{if(token==page) bar.setProgress(now);});
                }
            }
        };
    }
    void transfer(List<Media> chosen) {
        LinearLayout main=page(true);
        ProgressBar bar=progress(main,"正在加密并校验");
        TextView state=label(main,"",14,ACCENT,10);
        int token=page;
        byte[] session=key;
        io.execute(()->{
            List<Media> ready=new ArrayList<>();
            int success=0;
            ContentResolver cr=getContentResolver();
            for(int i=0;i<chosen.size();i++) {
                if (token!=page) return;
                Media m=chosen.get(i);
                String count="第 "+(i+1)+" 项 / 共 "+chosen.size()+" 项";
                runOnUiThread(()->{if(page==token)state.setText(count);});
                File dest=new File(vault,UUID.randomUUID()+".vault");
                try(InputStream in=cr.openInputStream(m.uri)) {
                    Vault.store(dest,session,in,m.size,m.mime,m.name,report(token,bar,m.size*2));
                    success++;
                    Media saved=Media.load(dest,session);
                    if (saved.thumbnail(cr,session)!=null && m.unchanged(cr)) ready.add(m);
                } catch(Exception ignored) {}
            }
            int done=success;
            runOnUiThread(()->{
                if(token!=page)return;
                cache.evictAll();
                album();
                String summary="已加密并校验 "+done+" 项。";
                if(done<chosen.size()) summary+="有 "+(chosen.size()-done)+" 项导入失败，原件已保留。请检查权限和可用空间。";
                if(done>ready.size()) summary+="有 "+(done-ready.size())+" 项无法预览或原件有变化，已保留原件。";
                if(ready.isEmpty()) {confirm("导入结果",summary,"关闭","知道了",()->{});return;}
                confirm("是否移走手机相册原件？",summary+"\n\n可将其中 "+ready.size()+" 项原件移至系统回收站。请先确认已另行备份，卸载应用或忘记密码后无法恢复。","保留原件","移到回收站",()->trash(ready));
            });
        });
    }
    void trash(List<Media> ready) {
        int token=page;
        busy=true;
        io.execute(()->{
            ContentResolver cr=getContentResolver();
            ArrayList<Uri> uris=new ArrayList<>();
            for(Media m:ready) {
                if(page!=token) return;
                if(m.unchanged(cr)) uris.add(m.uri);
            }
            runOnUiThread(()->{
                if(token!=page) return;
                busy=false;
                if(uris.size()!=ready.size()) {toast("原件发生变化，已全部保留");return;}
                try {
                    PendingIntent action=MediaStore.createTrashRequest(cr,uris,true);
                    startIntentSenderForResult(action.getIntentSender(),9,null,0,0,0);
                } catch(Exception e) {toast("系统未能移走原件，请在手机相册中手动处理");}
            });
        });
    }
    protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request==9) toast(result==RESULT_OK?"原件已移至系统回收站":"已保留手机相册原件");
    }
    static String describe(Collection<Media> items) {
        int videos=0;
        for(Media m:items) if(m.video()) videos++;
        int photos=items.size()-videos;
        if(photos==0) return videos+" 个视频";
        if(videos==0) return photos+" 张照片";
        return photos+" 张照片、"+videos+" 个视频";
    }
    void confirmExport(Media m) { confirmExport(Collections.singletonList(m)); }
    void confirmExport(List<Media> chosen) {
        if(chosen.isEmpty()) return;
        confirm("导回 "+chosen.size()+" 项到手机相册？",
                describe(chosen)+" 将以未加密副本保存到手机相册，有相册权限的应用也能看到。藏光相册里的原文件会保留。",
                "取消","导回相册",()->export(chosen));
    }
    void export(List<Media> chosen) {
        if(key==null || chosen.isEmpty())return;
        LinearLayout main=page(true);
        ProgressBar bar=progress(main,"正在导回手机相册");
        TextView state=label(main,"准备中…",14,ACCENT,10);
        AtomicBoolean stopped=new AtomicBoolean();
        add(main,action("停止导出",false,()->{
            stopped.set(true);
            state.setText("正在停止…");
        }),F,dp(48),20,0);
        int token=page;
        byte[] session=key;
        io.execute(()->{
            long total=0;
            for(Media m:chosen) total+=m.size;
            Vault.Progress overall=report(token,bar,Math.max(1,total));
            List<Media> failed=new ArrayList<>();
            int done=0;
            long offset=0;
            for(int i=0;i<chosen.size() && !stopped.get();i++) {
                if(token!=page)return;
                Media m=chosen.get(i);
                long base=offset;
                String count="第 "+(i+1)+" 项 / 共 "+chosen.size()+" 项";
                runOnUiThread(()->{if(token==page && !stopped.get())state.setText(count);});
                try {
                    m.export(getContentResolver(),session,bytes->{
                        if(stopped.get())throw new InterruptedIOException();
                        overall.update(base+bytes);
                    });
                    done++;
                } catch(Exception ex) {
                    if(stopped.get()) break;
                    failed.add(m);
                }
                offset+=m.size;
            }
            int success=done;
            runOnUiThread(()->{
                if(token!=page)return;
                album();
                if(success==chosen.size()) {
                    toast("已导回 "+success+" 项到手机相册的 Cangguang 文件夹");
                } else if(stopped.get()) {
                    toast("已停止。成功导回 "+success+" 项，私密原件全部保留");
                } else {
                    confirm("有 "+failed.size()+" 项未导回",
                            "已导回 "+success+" 项，私密原件全部保留。请检查可用空间后重试。",
                            "完成","只重试失败项",()->export(failed));
                }
            });
        });
    }

    void confirmDelete(Media m) { confirmDelete(Collections.singletonList(m)); }
    void confirmDelete(List<Media> chosen) {
        if(chosen.isEmpty())return;
        confirm("永久删除 "+chosen.size()+" 项？",
                "将从藏光相册删除 "+describe(chosen)+"，删除后无法恢复。手机相册里的副本不受影响。",
                "取消","永久删除",()->deleteItems(chosen));
    }
    private void deleteItems(List<Media> chosen) {
        LinearLayout main=page(true);
        ProgressBar bar=progress(main,"正在删除");
        int token=page;
        io.execute(()->{
            List<String> deleted=new ArrayList<>();
            int previous=-1;
            for(int i=0;i<chosen.size();i++) {
                if(token!=page)return;
                Media item=chosen.get(i);
                if(item.file.delete()) deleted.add(item.id());
                int percent=(i+1)*100/chosen.size();
                if(percent!=previous) {
                    previous=percent;
                    runOnUiThread(()->{if(page==token)bar.setProgress(percent);});
                }
            }
            runOnUiThread(()->{
                if(token!=page)return;
                for(String id:deleted) {
                    cache.remove(id);
                    covers.remove(id);
                    positions.remove(id);
                }
                album();
                int errors=chosen.size()-deleted.size();
                toast("已删除 "+deleted.size()+" 项"+(errors==0?"":"，"+errors+" 项删除失败"));
            });
        });
    }

    void view(Media m,List<Media> shown) {
        viewerMuted=false;
        view(m,shown,0);
    }
    void view(Media m,List<Media> shown,float entrance) {
        LinearLayout main=page(false);
        viewing=true;
        if(m.video()) {
            main.setPadding(0,0,0,0);
            root.setPadding(0,0,0,0);
            video=new VideoPlayer(this,m,shown,key,positions);
            add(main,video,F,F,0,0);
            root.requestApplyInsets();
            video.open();
            return;
        }
        main.setPadding(0,0,0,0);
        main.setBackgroundColor(Color.BLACK);
        PhotoPager pager=add(main,new PhotoPager(this,shown,shown.indexOf(m)),F,F,0,0);
        if(entrance!=0) pager.enter(entrance);
    }
    Bitmap videoCover(Media item) {
        Bitmap large=covers.get(item.id());
        return large!=null?large:cache.get(item.id());
    }
    private Bitmap loadCover(Media item,byte[] session) throws Exception {
        Bitmap b=covers.get(item.id());
        if(b==null) {
            android.util.DisplayMetrics dm=getResources().getDisplayMetrics();
            int edge=Math.min(1920,Math.max(dm.widthPixels,dm.heightPixels));
            b=item.videoFrame(session,edge);
            if(b!=null)b.prepareToDraw();
        }
        return b;
    }
    void warmCover(Media item,VideoPlayer viewer) {
        if(!item.video() || covers.get(item.id())!=null)return;
        int token=page;
        byte[] session=key;
        thumbs.execute(()->{
            if(token!=page || covers.get(item.id())!=null)return;
            try {
                Bitmap cover=loadCover(item,session);
                runOnUiThread(()->{
                    if(token!=page || video!=viewer || cover==null)return;
                    covers.put(item.id(),cover);
                    viewer.coverReady(item,cover);
                });
            } catch(Exception ignored) {}
        });
    }
    void loadPhoto(PhotoTile image,Media m,boolean full) {
        if(!image.request(full))return;
        Bitmap preview=m.video()?videoCover(m):cache.get(m.id());
        if(preview!=null && image.getDrawable()==null)image.show(preview,false);
        if(!full && preview!=null && (!m.video() || covers.get(m.id())!=null))return;
        int token=page;
        byte[] session=key;
        (full?io:thumbs).execute(()->{
            if(token!=page || !image.accepts(full))return;
            try {
                int limit=Runtime.getRuntime().maxMemory()>=256L*1024*1024?2560:1792;
                Bitmap b=m.video()?loadCover(m,session):full?m.picture(session,limit):m.thumbnail(getContentResolver(),session);
                runOnUiThread(()->{
                    if(token!=page || b==null || !image.accepts(full))return;
                    if(m.video())covers.put(m.id(),b);
                    else if(!full)cache.put(m.id(),b);
                    image.show(b,full);
                    if(full && image.isLongPhoto()) image.loadDetail(m,session,io);
                });
            } catch(Exception e) {
                if(full)runOnUiThread(()->{if(token==page)toast("无法预览，请尝试导出原文件");});
            }
        });
    }
    void releaseVideo() {
        if(video==null) return;
        VideoPlayer current=video;
        video=null;
        current.close();
        applyNormalInsets();
        root.requestApplyInsets();
    }
}
