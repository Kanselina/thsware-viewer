package com.kan.thswareviewer;
import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.*;
import android.text.*;
import android.util.Xml;
import android.view.*;
import android.widget.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import com.healthmarketscience.jackcess.*;
import java.io.*;
import java.util.*;
import java.util.zip.*;
import org.xmlpull.v1.*;

public class MainActivity extends Activity {
    TextView status; LinearLayout root, content; ScrollView scrollView; Button topFab;
    Database db; String curTable; List<String[]> curRows=new ArrayList<>(); List<String> curCols=new ArrayList<>();
    int shown=500; EditText search;
    byte[] qdyData; List<QdyParser.Table> qdyTables; Runnable backAction; List<Report.Sheet> qdyReports;
    boolean yidaMode=false; boolean gbqMode=false;
    QdyParser.Project qdgProject; QdyParser.Unit curUnit; String docTitle="";
    static final int C_PRIMARY=0xFF1565C0,C_BG=0xFFF2F5F9,C_CARD=0xFFFFFFFF,C_BORDER=0xFFB6C2CC,C_TEXT=0xFF1A2733,C_MUTED=0xFF5B6B78,C_ZEBRA=0xFFEFF4F9,C_EMPH=0xFFFBF0DD,C_TOTAL=0xFFE1EDF8,C_DIVIDER=0xFFD3DEE8;
    static final String[] KEYS={"清单","定额","工程","项目","材料","取费","费用","预算","工料","信息价"};
    static final String VERSION="v1.9";
    float tableScale=1f; TextView zoomLabel;
    String lastIntentKey=""; long lastIntentAt=0; Uri pendingUri; String pendingName;
    // v1.9 微信打开链路：待打开 Uri 持久化（进程被回收/冷启动也不丢）、
    // 打开中标志（防重只挡进行中的重复投递，不挡失败后重试）、可见进度弹窗
    volatile boolean opening=false; String openingKey="";
    ProgressDialog openingDlg;


    int dp(int v){ return Math.round(v*getResources().getDisplayMetrics().density); }
    GradientDrawable bg(int fill,int radius,int stroke,int strokeColor){ GradientDrawable d=new GradientDrawable();
        d.setColor(fill); d.setCornerRadius(dp(radius)); if(stroke>0) d.setStroke(Math.max(1,dp(stroke)/2),strokeColor); return d; }
    LinearLayout.LayoutParams lp(int w,int h,int top){ LinearLayout.LayoutParams l=new LinearLayout.LayoutParams(w,h); l.topMargin=dp(top); return l; }
    TextView tv(String text,int size,int color,boolean bold){ TextView t=new TextView(this); t.setText(text); t.setTextSize(size);
        t.setTextColor(color); if(bold) t.setTypeface(null,Typeface.BOLD); return t; }
    Button primaryBtn(String text){ Button b=new Button(this); b.setText(text); b.setTextColor(0xFFFFFFFF); b.setTextSize(16);
        b.setTypeface(null,Typeface.BOLD); b.setBackground(bg(C_PRIMARY,10,0,0)); b.setPadding(dp(16),dp(12),dp(16),dp(12));
        b.setStateListAnimator(null); return b; }
    Button secondaryBtn(String text){ Button b=new Button(this); b.setText(text); b.setTextColor(C_PRIMARY); b.setTextSize(15);
        b.setBackground(bg(C_CARD,10,1,C_BORDER)); b.setPadding(dp(16),dp(10),dp(16),dp(10)); b.setStateListAnimator(null); return b; }
    View card(String title,String sub,View.OnClickListener click){ LinearLayout c=new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL); c.setBackground(bg(C_CARD,12,1,C_BORDER));
        c.setPadding(dp(16),dp(13),dp(16),dp(13)); c.setElevation(dp(1));
        TextView t=tv(title,16,C_TEXT,true); c.addView(t);
        if(sub!=null&&!sub.isEmpty()){ TextView st=tv(sub,13,C_MUTED,false); st.setPadding(0,dp(3),0,0); c.addView(st); }
        c.setOnClickListener(click); c.setLayoutParams(lp(-1,-2,10)); return c; }
    TextView sectionTitle(String text){ TextView t=tv(text,17,C_TEXT,true); t.setPadding(dp(2),dp(16),0,dp(2)); return t; }
    protected void onCreate(Bundle b){ super.onCreate(b);
        // 固定标题栏：标题在左，竖三点菜单在最右侧
        LinearLayout titleBar=new LinearLayout(this); titleBar.setOrientation(LinearLayout.HORIZONTAL);
        titleBar.setBackgroundColor(C_PRIMARY); titleBar.setGravity(Gravity.CENTER_VERTICAL);
        titleBar.setPadding(dp(18),dp(10),dp(6),dp(10)); titleBar.setElevation(dp(4));
        TextView title=tv("斯维尔清单查看器",20,0xFFFFFFFF,true);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1f)); titleBar.addView(title);
        Button menu=new Button(this); menu.setText("⋮"); menu.setTextColor(0xFFFFFFFF); menu.setTextSize(24);
        menu.setBackgroundColor(0x00000000); menu.setStateListAnimator(null);
        menu.setPadding(dp(14),dp(2),dp(14),dp(6)); menu.setContentDescription("菜单");
        menu.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        menu.setOnClickListener(v->{ PopupMenu pm=new PopupMenu(this,v);
            pm.getMenu().add(0,1,0,"关于");
            pm.setOnMenuItemClickListener(item->{ if(item.getItemId()==1){ showAbout(); return true; } return false; });
            pm.show(); });
        titleBar.addView(menu);
        scrollView=new ScrollView(this); scrollView.setBackgroundColor(C_BG);
        root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(16),dp(16),dp(16),dp(24));
        LinearLayout head=new LinearLayout(this); head.setOrientation(LinearLayout.VERTICAL);
        head.setBackground(bg(C_PRIMARY,14,0,0)); head.setPadding(dp(18),dp(18),dp(18),dp(18));
        head.addView(tv("斯维尔清单查看器",23,0xFFFFFFFF,true));
        TextView sub=tv("直接打开斯维尔工程文件 .Qdy7/.Qdg7 与易达计价文件 .YQGMG 查看预算书报表（只读），也可打开 .xlsx/.csv/.xml，附带 .mdb 查看；广联达 .GBQ7 未加密版可直接查看报表，强加密版给出导出指引。",13,0xFFD6E6F5,false);
        sub.setPadding(0,dp(6),0,0); head.addView(sub); root.addView(head);
        Button open=primaryBtn("选择文件 (.Qdy/.Qdg/.YQGMG/.GBQ7/.xlsx/.csv/.xml/.mdb)"); open.setOnClickListener(v->pick());
        open.setLayoutParams(lp(-1,-2,14)); root.addView(open);
        Button sample=secondaryBtn("打开内置示例清单 (xlsx)"); sample.setOnClickListener(v->openSample());
        sample.setLayoutParams(lp(-1,-2,10)); root.addView(sample);
        status=tv("未打开文件",14,C_MUTED,false); status.setBackground(bg(C_CARD,10,1,C_BORDER));
        status.setPadding(dp(14),dp(11),dp(14),dp(11)); status.setLayoutParams(lp(-1,-2,12)); root.addView(status);
        content=new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL); root.addView(content);
        scrollView.addView(root);
        LinearLayout outer=new LinearLayout(this); outer.setOrientation(LinearLayout.VERTICAL);
        outer.addView(titleBar);
        outer.addView(scrollView,new LinearLayout.LayoutParams(-1,0,1f));
        // 返回顶部浮动按钮：右下角，滚动离开顶部后显示
        FrameLayout frame=new FrameLayout(this); frame.addView(outer);
        topFab=new Button(this); topFab.setText("↑"); topFab.setTextColor(0xFFFFFFFF); topFab.setTextSize(14);
        topFab.setTypeface(null,Typeface.BOLD); topFab.setBackground(bg(C_PRIMARY,14,0,0));
        topFab.setStateListAnimator(null); topFab.setElevation(dp(6)); topFab.setContentDescription("返回顶部");
        topFab.setPadding(0,0,0,dp(2)); topFab.setVisibility(View.GONE);
        FrameLayout.LayoutParams fabLp=new FrameLayout.LayoutParams(dp(28),dp(28));
        fabLp.gravity=Gravity.BOTTOM|Gravity.END; fabLp.setMargins(0,0,dp(18),dp(22));
        topFab.setLayoutParams(fabLp);
        topFab.setOnClickListener(v->scrollView.smoothScrollTo(0,0));
        frame.addView(topFab);
        scrollView.setOnScrollChangeListener((v,x,y,ox,oy)->
            topFab.setVisibility(y>dp(500)?View.VISIBLE:View.GONE));
        setContentView(frame);
        handleIntent(getIntent()); // 文件管理器点 .Qdy7/.Qdg7 直接打开
        checkPending(); // 冷启动兜底：上次微信投递后进程被回收，待打开文件还在
    }
    protected void onNewIntent(Intent intent){ super.onNewIntent(intent);
        setIntent(intent); handleIntent(intent); }
    protected void onResume(){ super.onResume();
        // 冷/热启动兜底：intent 在界面就绪前到达、被系统延迟或进程被回收时，
        // 回到前台再处理待打开文件（内存中的优先，其次持久化的）
        if(pendingUri!=null&&!opening){ Uri u=pendingUri; pendingUri=null; openUri(u); }
        else checkPending(); }
    // 待打开文件持久化：微信点「允许」后若本进程被系统回收/重启，Uri 不丢；
    // 只保留 10 分钟内的，过期清掉避免日后手动开 App 时突然打开旧文件
    void savePending(Uri u,String name){ try{
        getSharedPreferences("pending",MODE_PRIVATE).edit()
            .putString("uri",u.toString()).putString("name",name)
            .putLong("at",System.currentTimeMillis()).apply(); }catch(Exception ignored){} }
    void clearPending(){ pendingUri=null; pendingName=null; try{
        getSharedPreferences("pending",MODE_PRIVATE).edit().clear().apply(); }catch(Exception ignored){} }
    void checkPending(){ if(opening||status==null) return; try{
        SharedPreferences sp=getSharedPreferences("pending",MODE_PRIVATE);
        String s=sp.getString("uri",null); long at=sp.getLong("at",0);
        if(s==null) return;
        if(System.currentTimeMillis()-at>10*60*1000){ clearPending(); return; }
        // 已在处理同一文件就不重复；否则兜底打开（打开成功/失败弹窗后都会清掉）
        if(s.equals(openingKey)) return;
        openUri(Uri.parse(s));
    }catch(Exception ignored){} }
    // 处理文件管理器传入的文件：ACTION_VIEW 的 data、ACTION_SEND 的 EXTRA_STREAM、
    // 以及 ClipData 里的 Uri 都认；拿不到文件时明确弹窗提示，不无反应（v1.6）
    void handleIntent(Intent intent){
        if(intent==null) return;
        String act=intent.getAction();
        if(!Intent.ACTION_VIEW.equals(act)&&!Intent.ACTION_SEND.equals(act)) return;
        Uri u=intent.getData();
        if(u==null){ Object s=intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if(s instanceof Uri) u=(Uri)s; }
        if(u==null&&intent.getClipData()!=null&&intent.getClipData().getItemCount()>0)
            u=intent.getClipData().getItemAt(0).getUri();
        if(u==null){ status.setText("没有收到要打开的文件，请点「选择文件」手动选。");
            Toast.makeText(this,"没有收到要打开的文件",Toast.LENGTH_LONG).show(); return; }
        // 对方给了持久授权就收下，避免之后读不到；没给也不报错，临时授权够本次读取
        try{ if((intent.getFlags()&Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)!=0)
            getContentResolver().takePersistableUriPermission(u,Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }catch(Exception ignored){}
        String name=displayName(u);
        // 防重：只挡「正在打开同一文件」时的重复投递（微信点允许可能投递两次）；
        // 上次已结束（成功或失败弹窗）后再点，一律重新打开，不会被防重挡住
        String key=act+"|"+u.toString(); long now=System.currentTimeMillis();
        if(opening&&key.equals(openingKey)) return;
        if(key.equals(lastIntentKey)&&now-lastIntentAt<1500&&opening) return;
        lastIntentKey=key; lastIntentAt=now;
        savePending(u,name); // 先持久化再打开：进程被回收也能兜底
        if(status==null){ pendingUri=u; pendingName=name; return; }
        openUri(u);
    }
    void showOpening(String name,String stage){ runOnUiThread(()->{
        if(isFinishing()||isDestroyed()) return;
        status.setText("正在打开："+name+" …"+stage);
        try{ if(openingDlg==null||!openingDlg.isShowing()){
                openingDlg=new ProgressDialog(this);
                openingDlg.setTitle("正在打开");
                openingDlg.setCancelable(false);
                openingDlg.show(); }
            openingDlg.setMessage(name+"\n"+stage);
        }catch(Exception ignored){} }); }
    void hideOpening(){ runOnUiThread(()->{ try{
        if(openingDlg!=null&&openingDlg.isShowing()) openingDlg.dismiss(); }catch(Exception ignored){}
        openingDlg=null; }); }
    // 来源给出的文件大小（微信/文件管理器一般会给），读不到返回 -1
    long expectedSize(Uri u){ try(android.database.Cursor c=getContentResolver().query(u,null,null,null,null)){
        if(c!=null&&c.moveToFirst()){ int i=c.getColumnIndex(OpenableColumns.SIZE);
            if(i>=0&&!c.isNull(i)) return c.getLong(i); } }catch(Exception ignored){}
        return -1; }
    void openUri(Uri u){
        String name=displayName(u);
        if(opening&&u.toString().equals(openingKey)) return;
        opening=true; openingKey=u.toString();
        savePending(u,name);
        showOpening(name,"读取文件中，请稍候…"); // 打开过程可见，不再点允许没反应
        new Thread(()->{
            // 微信等应用给的是临时授权：立即复制到缓存，失败自动重试3次（间隔递增），
            // 避免文件未下载完/授权延迟导致的偶发无反应；缓存文件唯一命名防并发覆盖
            Exception last=null; long expected=expectedSize(u);
            for(int attempt=1;attempt<=3;attempt++){
                try{ if(attempt>1) showOpening(name,"第 "+attempt+" 次重试读取…");
                    File f=new File(getCacheDir(),"picked-"+System.currentTimeMillis()+"-"+attempt+".bin");
                    long copied=0;
                    try(InputStream in=getContentResolver().openInputStream(u);
                        OutputStream out=new FileOutputStream(f)){
                        if(in==null) throw new IOException("读不到文件内容");
                        byte[] buf=new byte[8192]; int n;
                        while((n=in.read(buf))>0){ out.write(buf,0,n); copied+=n; } }
                    // 完整性校验：0 字节或比来源大小小 = 没下载完/截断，明确提示重新下载
                    if(copied==0) throw new IOException("文件是空的（0 字节），可能还没下载完");
                    if(expected>0&&copied<expected)
                        throw new IOException("文件不完整：应为 "+expected+" 字节，只读到 "+copied
                            +" 字节，可能还没下载完或已截断");
                    showOpening(name,"解析报表中…");
                    dispatch(f,name);
                    opening=false; openingKey=""; clearPending(); hideOpening(); return;
                }catch(Exception e){ last=e;
                    if(attempt<3){ try{ Thread.sleep(600L*attempt); }catch(Exception ignored){} } }
            }
            opening=false; openingKey=""; clearPending(); hideOpening();
            String guide="\n\n微信里打不开时这样处理：\n"
                +"1. 回微信先点开文件等它下载完，再点右上角「…」→ 用其他应用打开 → 选「斯维尔清单查看器」；\n"
                +"2. 还不行就在微信里长按文件保存/下载到手机，再到文件管理器里点这个文件选本查看器打开；\n"
                +"3. 或先打开本程序，点「选择文件」手动选保存到手机的这个文件。";
            if(last instanceof SecurityException||last instanceof FileNotFoundException)
                openFail(name,"微信给的临时读取授权已失效或文件还没下载到手机（已重试3次）。"
                    +guide+"\n\n错误："+last);
            else
                openFail(name,"打不开（已重试3次）："+(last==null?"未知错误":last.getClass().getSimpleName()+": "+last.getMessage())
                    +guide+"\n\n文件名："+name+"\n来源："+u);
        }).start();
    }
    void openFail(String name,String msg){ hideOpening();
        runOnUiThread(()->{ if(isFinishing()||isDestroyed()) return;
        status.setText("打开失败："+name+"\n"+msg);
        new AlertDialog.Builder(this).setTitle("打开失败："+name).setMessage(msg)
            .setPositiveButton("知道了",null).show(); }); }
    void showAbout(){ new AlertDialog.Builder(this).setTitle("关于")
        .setMessage("斯维尔清单查看器 "+VERSION+"\n\n作者：Kan\n作者邮箱：kanselina@usa.com\n\n本工具仅供本人使用，不作商业用途。")
        .setPositiveButton("确定",null).show(); }
    // 数值统一两位小数，去浮点长尾；整数保持原样
    static String fmtNum(double v){ if(Double.isNaN(v)||Double.isInfinite(v)) return String.valueOf(v);
        String s=String.format(Locale.US,"%.2f",v);
        if(s.contains(".")) s=s.replaceAll("0+$","").replaceAll("\\.$","");
        return s.equals("-0")?"0":s; }
    static String fmtCell(Object o){ if(o==null) return "";
        if(o instanceof Double||o instanceof Float||o instanceof java.math.BigDecimal)
            return fmtNum(((Number)o).doubleValue());
        return String.valueOf(o); }
    static String fmtNumeric(String v){ // xlsx 数值单元格：纯数字才格式化，编码类文本不动
        if(v==null) return ""; String t=v.trim();
        if(!t.matches("-?[0-9]+(\\.[0-9]+)?([eE][+-]?[0-9]+)?")) return v;
        try{ return fmtNum(Double.parseDouble(t)); }catch(Exception e){ return v; } }
    void pick(){ Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT); i.setType("*/*"); i.addCategory(Intent.CATEGORY_OPENABLE); startActivityForResult(i,1); }
    protected void onActivityResult(int req,int res,Intent data){ super.onActivityResult(req,res,data);
        if(req==1&&res==RESULT_OK&&data!=null&&data.getData()!=null){ openUri(data.getData()); }
        if(req==2&&res==RESULT_OK&&data!=null){ exportCsv(data.getData()); }
        if(req==3&&res==RESULT_OK&&data!=null){ exportPdf(data.getData()); }
    }
    void openSample(){ new Thread(()->{ try{ File f=new File(getCacheDir(),"sample.xlsx");
        try(InputStream in=getAssets().open("sample.xlsx"); OutputStream out=new FileOutputStream(f)){ byte[] buf=new byte[8192]; int n; while((n=in.read(buf))>0) out.write(buf,0,n); }
        dispatch(f,"sample.xlsx");
    }catch(Exception e){ err(e);} }).start(); }
    String displayName(Uri u){ try(android.database.Cursor c=getContentResolver().query(u,null,null,null,null)){
        if(c!=null&&c.moveToFirst()){ int i=c.getColumnIndex(OpenableColumns.DISPLAY_NAME); if(i>=0&&c.getString(i)!=null) return c.getString(i);} }catch(Exception e){}
        // content Uri 查不到显示名时，从路径最后一段取文件名（解码 %2F 等）
        try{ String seg=u.getLastPathSegment();
            if(seg!=null){ seg=Uri.decode(seg); int s=Math.max(seg.lastIndexOf('/'),seg.lastIndexOf(':'));
                if(s>=0) seg=seg.substring(s+1); if(!seg.isEmpty()) return seg; } }catch(Exception e){}
        return "文件"; }
    void dispatch(File f,String name) throws Exception {
        byte[] head=new byte[GbqParser.HEADER_LEN]; int hn=0;
        try(InputStream in=new FileInputStream(f)){ int k; while(hn<head.length&&(k=in.read(head,hn,head.length-hn))>0) hn+=k; }
        String low=name.toLowerCase();
        if(low.endsWith(".gbq7")||GbqParser.isGbq(head,hn)){ openGbq(f,name,head,hn); return; }
        if(YidaParser.isYida(head,hn)||low.endsWith(".yqgmg")){ openYida(f,name); return; }
        if(QdyParser.isQdg(head,hn)){ openQdg(f,name); return; }
        if(QdyParser.isQdy(head,hn)){ openQdy(f,name); return; }
        if(low.endsWith(".qdy")||low.contains(".qdy")||low.contains(".qdg")){
            openFail(name,"不是斯维尔工程文件：文件头没有 ThSware Database 标识，"
                +"可能选错了文件、文件已损坏，或微信里还没下载完整。\n\n"
                +"请回微信等文件下载完再打开；或保存到手机后从文件管理器打开。");
            return;
        }
        if(GbqOpenParser.isZip(head,hn)&&GbqOpenParser.isOpenGbq(f)){ openGbq(f,name,head,hn); return; }
        if(hn>=2&&head[0]=='P'&&head[1]=='K'){ openXlsx(f,name); return; }
        if(low.endsWith(".csv")){ openCsv(f,name); return; }
        if(low.endsWith(".xml")){ openXml(f,name); return; }
        if(low.endsWith(".xls")){ openFail(name,"旧版 .xls 暂不支持，请另存为 .xlsx 后查看。"); return; }
        if(low.endsWith(".mdb")||low.endsWith(".accdb")
            ||(hn>19&&new String(head,4,15,java.nio.charset.StandardCharsets.US_ASCII).startsWith("Standard Jet DB"))
            ||(hn>19&&new String(head,4,15,java.nio.charset.StandardCharsets.US_ASCII).startsWith("Standard ACE DB"))){
            openDb(f,name); return; }
        // v1.6 文件关联放宽后，其它未知类型文件也可能被选进来：明确提示，不无反应
        openFail(name,"这不是本查看器支持的计价文件。\n\n支持：斯维尔 .Qdy7/.Qdg7、易达 .YQGMG、"
            +"广联达 .GBQ7（未加密可直接查看、强加密给指引），以及 .xlsx/.csv/.xml/.mdb。");
    }
    // ---------- 广联达 GCCP7 GBQ7：未加密(ZIP)直接报表，强加密仅指引 ----------
    void openGbq(File f,String name,byte[] head,int hn){
        qdgProject=null; curUnit=null; yidaMode=false; gbqMode=false; backAction=null;
        if(GbqOpenParser.isZip(head,hn)){ openGbqOpen(f,name); return; }
        GbqParser.Info info=GbqParser.parse(head,hn,f.length());
        docTitle=name.replaceFirst("(?i)\\.gbq7$","");
        runOnUiThread(()->{
            content.removeAllViews();
            if(scrollView!=null) scrollView.post(()->scrollView.scrollTo(0,0));
            if(!info.valid){
                status.setText("打不开："+name+"\n"+info.problem);
                content.addView(sectionTitle("无法识别为广联达 GBQ7 文件"));
                TextView t=tv(info.problem+"\n\n请确认选的是广联达 GCCP7 的 .GBQ7 工程文件，"
                    +"且文件已完整下载/复制（当前大小 "+GbqParser.fmtSize(info.fileSize)+"）。",15,C_TEXT,false);
                t.setPadding(dp(2),dp(8),dp(2),0); content.addView(t);
                return;
            }
            status.setText(name+"\n广联达 GCCP7 工程文件 · "+GbqParser.fmtSize(info.fileSize));
            content.addView(sectionTitle("广联达 GCCP7 工程文件 (.GBQ7)"));
            StringBuilder sb=new StringBuilder();
            sb.append("已识别为广联达 GCCP7 工程文件。\n\n");
            sb.append("文件：").append(name).append("\n");
            sb.append("大小：").append(GbqParser.fmtSize(info.fileSize)).append("\n");
            sb.append("工程 GUID：").append(info.guid).append("\n");
            if(!info.maskedLock.isEmpty())
                sb.append("疑似加密锁号：").append(info.maskedLock).append("（已打码）\n");
            sb.append("\n该格式强加密（文件头之后为密文），没有工程密码/加密锁无法直接查看清单内容，"
                +"本查看器不解析密文。");
            TextView infoTv=tv(sb.toString(),15,C_TEXT,false);
            infoTv.setBackground(bg(C_CARD,12,1,C_BORDER));
            infoTv.setPadding(dp(16),dp(14),dp(16),dp(14));
            infoTv.setLayoutParams(lp(-1,-2,10)); content.addView(infoTv);
            content.addView(sectionTitle("怎么查看这个工程"));
            TextView guide=tv("1. 在电脑上用广联达 GCCP7 打开该工程，导出 Excel（.xlsx）报表"
                +"（如分部分项清单计价表、单位工程汇总表等）；\n"
                +"2. 把导出的 .xlsx 传到手机，用本查看器打开即可查看、搜索、导出 CSV/PDF；\n"
                +"3. 或者：若能提供工程密码，或在 GCCP7 里另存为未加密格式，可再联系接入直接解析。",
                15,C_TEXT,false);
            guide.setPadding(dp(2),dp(8),dp(2),0); content.addView(guide);
            Button pickXlsx=primaryBtn("选择导出的 Excel (.xlsx) 打开");
            pickXlsx.setLayoutParams(lp(-1,-2,16));
            pickXlsx.setOnClickListener(v->pick()); content.addView(pickXlsx);
        });
    }
    void openGbqOpen(File f,String name){
        new Thread(()->{ try{
            GbqOpenParser.Result r=GbqOpenParser.parse(f);
            qdyReports=r.sheets; gbqMode=true;
            docTitle=r.project.isEmpty()?name.replaceFirst("(?i)\\.gbq7$",""):r.project;
            final String head=(r.project.isEmpty()?name:"工程："+r.project)
                +"\n造价 "+fmtMoney(r.total)+" 元 · 广联达 GBQ7（未加密）";
            runOnUiThread(()->{ status.setText(head); showQdyTables(); });
        }catch(Exception e){
            runOnUiThread(()->{ status.setText("打不开："+name+"\n"+e.getMessage());
                content.removeAllViews();
                content.addView(sectionTitle("广联达 GBQ7 解析失败"));
                TextView t=tv(e.getMessage()+"\n\n可在电脑上用广联达 GCCP7 打开该工程，"
                    +"导出 Excel（.xlsx）报表后用本查看器打开。",15,C_TEXT,false);
                t.setPadding(dp(2),dp(8),dp(2),0); content.addView(t);
                Button pickXlsx=primaryBtn("选择导出的 Excel (.xlsx) 打开");
                pickXlsx.setLayoutParams(lp(-1,-2,16));
                pickXlsx.setOnClickListener(v->pick()); content.addView(pickXlsx);
            });
        } }).start();
    }
    // ---------- 易达计价 YQGMG ----------
    void openYida(File f,String name) throws Exception {
        qdgProject=null; curUnit=null; yidaMode=true; gbqMode=false;
        byte[] data=java.nio.file.Files.readAllBytes(f.toPath());
        Map<String,byte[]> entries=YidaParser.entries(data);
        byte[] report=entries.get("report/report.dat");
        if(report==null||report.length<16||!new String(report,0,15,"ISO-8859-1").startsWith("SQLite format 3"))
            throw new IOException("易达文件内没有 report/report.dat 报表库，无法生成报表（可能需在易达里先计算/保存）");
        File dbFile=new File(getCacheDir(),"yida-report.db");
        java.nio.file.Files.write(dbFile.toPath(),report);
        qdyReports=YidaParser.buildReports(dbFile);
        String proj=YidaParser.projectName(entries);
        docTitle=proj.isEmpty()?name.replaceFirst("(?i)\\.yqgmg$",""):proj;
        String total="";
        for(Report.Sheet sh:qdyReports) if(sh.name.contains("汇总"))
            for(String[] r:sh.rows) if(r[1].contains("计")&&r[0].isEmpty()) total=r[2];
        final String head=(proj.isEmpty()?name:"工程："+proj)+(total.isEmpty()?"":"\n造价 "+total+" 元");
        runOnUiThread(()->{ status.setText(head); showQdyTables(); });
    }
    // ---------- 斯维尔 Qdy ----------
    void openQdy(File f,String name) throws Exception {
        qdgProject=null; curUnit=null; yidaMode=false; gbqMode=false;
        qdyData=java.nio.file.Files.readAllBytes(f.toPath());
        qdyTables=QdyParser.listTables(qdyData);
        // 工程名（若有）显示在状态栏
        String proj="";
        for(QdyParser.Table t:qdyTables) if(t.name.equals("TProjectInfo")&&t.rowCount>0){
            try{ List<String[]> r=QdyParser.loadRows(qdyData,t); int i=t.cols.indexOf("Name");
                if(i>=0&&!r.isEmpty()) proj="工程："+r.get(0)[i]+"\n"; }catch(Exception e){}
            break;
        }
        try{ qdyReports=Report.build(qdyData,qdyTables); }catch(Exception e){ qdyReports=null; }
        docTitle=proj.isEmpty()?"":proj.trim().replaceFirst("^工程：","");
        final String head=(proj.isEmpty()?name:proj.trim());
        runOnUiThread(()->{ status.setText(head); showQdyTables(); });
    }
    // ---------- 斯维尔 Qdg 项目工程（多子单位） ----------
    void openQdg(File f,String name) throws Exception { yidaMode=false; gbqMode=false;
        byte[] data=java.nio.file.Files.readAllBytes(f.toPath());
        qdgProject=QdyParser.parseProject(data); docTitle=qdgProject.name;
        runOnUiThread(()->{ status.setText("项目："+qdgProject.name+"\n造价 "+fmtMoney(qdgProject.total)+" 元 · "+qdgProject.units.size()+" 个子单位工程");
            showUnits(); });
    }
    static String fmtMoney(double v){ return String.format(Locale.US,"%.2f",v); }
    void showUnits(){ content.removeAllViews(); backAction=this::showUnits; curUnit=null;
        content.addView(sectionTitle("项目汇总"));
        content.addView(card("D.1 工程项目最高投标限价汇总表",
            qdgProject.units.size()+" 个子单位工程 · 合计 "+fmtMoney(qdgProject.total)+" 元",v->loadProjectD1()));
        if(!qdgProject.otherFee.isEmpty())
            content.addView(card("工程建设其他费表",qdgProject.otherFee.size()+" 行",v->loadOtherFee()));
        content.addView(sectionTitle("子单位工程"));
        for(QdyParser.Unit u:qdgProject.units){
            content.addView(card(shortUnitName(u.name),"造价 "+fmtMoney(u.total)+" 元",v->openUnit(u))); }
    }
    String shortUnitName(String n){ // 去掉项目名前缀，只留子单位名
        String p=qdgProject.name;
        if(n.startsWith(p+"-")) return n.substring(p.length()+1);
        if(n.startsWith(p)) return n.substring(p.length()).replaceFirst("^-","");
        return n;
    }
    void loadProjectD1(){ curTable="D.1 工程项目最高投标限价汇总表";
        curCols=Arrays.asList("序号","汇总内容","金额(元)","其中:安全文明施工费(元)","暂估价(元)","暂列金额(元)");
        curRows=new ArrayList<>(); double aq=0; for(QdyParser.Unit u:qdgProject.units) aq+=u.aqwm;
        curRows.add(new String[]{"1",qdgProject.name,fmtMoney(qdgProject.total),fmtMoney(aq),"",""});
        curRows.add(new String[]{"1.1",qdgProject.name,fmtMoney(qdgProject.total),fmtMoney(aq),"",""});
        for(int i=0;i<qdgProject.units.size();i++){ QdyParser.Unit u=qdgProject.units.get(i);
            curRows.add(new String[]{"1.1."+(i+1),u.name,fmtMoney(u.total),fmtMoney(u.aqwm),"",""}); }
        curRows.add(new String[]{"","工程建设其他费","","","",""});
        curRows.add(new String[]{"","设备及工器具购置费","","","",""});
        curRows.add(new String[]{"","合计",fmtMoney(qdgProject.total),fmtMoney(aq),"",""});
        shown=500; backAction=this::showUnits; showData();
    }
    void loadOtherFee(){ curTable="工程建设其他费表";
        curCols=Arrays.asList("序号","项目名称","工作内容","计量单位","工程量","单价(元)","合价(元)","备注");
        curRows=new ArrayList<>(qdgProject.otherFee);
        curRows.add(new String[]{"","合计","","","","","",""});
        shown=500; backAction=this::showUnits; showData();
    }
    void openUnit(QdyParser.Unit u){ status.setText("正在打开 "+shortUnitName(u.name)+" …");
        new Thread(()->{ try{ curUnit=u; qdyData=u.data; qdyTables=QdyParser.listTables(qdyData);
            try{ qdyReports=Report.build(qdyData,qdyTables); }catch(Exception e){ qdyReports=null; }
            docTitle=u.name;
            runOnUiThread(()->{ status.setText(u.name+"\n造价 "+fmtMoney(u.total)+" 元"); showQdyTables(); });
        }catch(Exception e){ err(e);} }).start();
    }
    void showQdyTables(){ content.removeAllViews(); backAction=this::showQdyTables;
        if(qdgProject!=null){ Button back=secondaryBtn("← 返回子单位工程列表"); back.setLayoutParams(lp(-1,-2,10));
            back.setOnClickListener(v->showUnits()); content.addView(back);
            if(curUnit!=null) content.addView(sectionTitle(curUnit.name)); }
        content.addView(sectionTitle(gbqMode?"广联达计价报表":yidaMode?"易达计价报表":"预算书报表"));
        String[] reports={"封面","D.1 工程项目最高投标限价汇总表","D.2 单位工程最高投标限价汇总表","E.1 分部分项工程项目清单计价表","E.2 措施项目清单计价表","E.5 增值税计价表"};
        int n=qdyReports!=null?qdyReports.size():reports.length;
        for(int i=0;i<n;i++){ final int idx=i;
            String title=qdyReports!=null?qdyReports.get(idx).name:reports[i];
            String sub=qdyReports!=null?qdyReports.get(idx).rows.size()+" 行":"";
            content.addView(card(title,sub,v->loadReport(idx))); }
        if(yidaMode||gbqMode) return;
        // 原始数据表默认不显示，藏进高级入口
        Button adv=secondaryBtn("高级：原始数据表"); adv.setTextSize(13); adv.setTextColor(C_MUTED);
        adv.setLayoutParams(lp(-1,-2,18)); content.addView(adv);
        LinearLayout raw=new LinearLayout(this); raw.setOrientation(LinearLayout.VERTICAL); raw.setVisibility(View.GONE);
        for(QdyParser.Table t:qdyTables){ raw.addView(card(t.name,t.rowCount+" 行 × "+t.cols.size()+" 字段",v->loadQdyTable(t))); }
        content.addView(raw);
        adv.setOnClickListener(v->{ boolean show=raw.getVisibility()!=View.VISIBLE;
            raw.setVisibility(show?View.VISIBLE:View.GONE);
            adv.setText(show?"收起原始数据表":"高级：原始数据表"); });
    }
    void loadQdyTable(QdyParser.Table t){ status.setText("正在读取 "+t.name+" …");
        new Thread(()->{ try{ curTable=t.name; curCols=new ArrayList<>(t.cols);
            curRows=QdyParser.loadRows(qdyData,t);
            shown=pageSize(); runOnUiThread(this::showData);
        }catch(Exception e){ err(e);} }).start();
    }
    void loadReport(int idx){ status.setText("正在生成报表 …");
        new Thread(()->{ try{ Report.Sheet sh=(qdyReports!=null?qdyReports:Report.build(qdyData,qdyTables)).get(idx);
            curTable=sh.name; curCols=new ArrayList<>(sh.cols); curRows=sh.rows;
            shown=500; runOnUiThread(this::showData);
        }catch(Exception e){ err(e);} }).start();
    }
    int pageSize(){ int c=Math.max(1,curCols.size()); return c<=32?500:Math.max(20,8000/c); }
    // ---------- xlsx ----------
    List<String> sheetNames; Map<String,String> sheetPaths; List<String> shared; File xlsxFile;
    void openXlsx(File f,String name) throws Exception {
        xlsxFile=f; shared=new ArrayList<>(); sheetNames=new ArrayList<>(); sheetPaths=new LinkedHashMap<>();
        try(ZipFile z=new ZipFile(f)){
            ZipEntry ss=z.getEntry("xl/sharedStrings.xml");
            if(ss!=null){ XmlPullParser x=Xml.newPullParser(); x.setInput(z.getInputStream(ss),"UTF-8");
                StringBuilder cur=null; int ev; while((ev=x.next())!=XmlPullParser.END_DOCUMENT){
                    if(ev==XmlPullParser.START_TAG&&x.getName().equals("si")) cur=new StringBuilder();
                    else if(ev==XmlPullParser.TEXT&&cur!=null) cur.append(x.getText());
                    else if(ev==XmlPullParser.END_TAG&&x.getName().equals("si")&&cur!=null){ shared.add(cur.toString()); cur=null; } } }
            ZipEntry wb=z.getEntry("xl/workbook.xml"); List<String[]> sheets=new ArrayList<>();
            if(wb!=null){ XmlPullParser x=Xml.newPullParser(); x.setInput(z.getInputStream(wb),"UTF-8"); int ev;
                while((ev=x.next())!=XmlPullParser.END_DOCUMENT) if(ev==XmlPullParser.START_TAG&&x.getName().equals("sheet")){
                    String rid=x.getAttributeValue("http://schemas.openxmlformats.org/officeDocument/2006/relationships","id");
                    if(rid==null) rid=x.getAttributeValue(null,"r:id");
                    sheets.add(new String[]{x.getAttributeValue(null,"name"),rid}); } }
            Map<String,String> rels=new HashMap<>();
            ZipEntry rel=z.getEntry("xl/_rels/workbook.xml.rels");
            if(rel!=null){ XmlPullParser x=Xml.newPullParser(); x.setInput(z.getInputStream(rel),"UTF-8"); int ev;
                while((ev=x.next())!=XmlPullParser.END_DOCUMENT) if(ev==XmlPullParser.START_TAG&&x.getName().equals("Relationship"))
                    rels.put(x.getAttributeValue(null,"Id"),x.getAttributeValue(null,"Target")); }
            for(String[] s:sheets){ String target=rels.get(s[1]); if(target==null) continue;
                if(!target.startsWith("xl/")) target="xl/"+target.replaceFirst("^/","");
                sheetNames.add(s[0]); sheetPaths.put(s[0],target); }
        }
        if(sheetNames.isEmpty()) throw new IOException("xlsx 里没找到工作表");
        docTitle=name.replaceFirst("(?i)\\.xlsx$","");
        runOnUiThread(()->{ status.setText(name+"："+sheetNames.size()+" 张工作表"); showSheets(); });
    }
    void showSheets(){ content.removeAllViews(); backAction=this::showSheets;
        for(String n:sheetNames){ Button btn=new Button(this); btn.setText(n); btn.setGravity(Gravity.LEFT);
            btn.setOnClickListener(v->loadSheet(n)); content.addView(btn); } }
    void loadSheet(String name){ status.setText("正在读取 "+name+" …");
        new Thread(()->{ try{ curTable=name; curRows=new ArrayList<>(); int maxCol=0;
            try(ZipFile z=new ZipFile(xlsxFile)){ ZipEntry e=z.getEntry(sheetPaths.get(name));
                XmlPullParser x=Xml.newPullParser(); x.setInput(z.getInputStream(e),"UTF-8");
                TreeMap<Integer,String> row=null; String type=null,ref=null; StringBuilder val=null; boolean inV=false,inIs=false; int ev;
                while((ev=x.next())!=XmlPullParser.END_DOCUMENT){
                    if(ev==XmlPullParser.START_TAG){ String tn=x.getName();
                        if(tn.equals("row")) row=new TreeMap<>();
                        else if(tn.equals("c")){ type=x.getAttributeValue(null,"t"); ref=x.getAttributeValue(null,"r"); val=new StringBuilder(); }
                        else if(tn.equals("v")||tn.equals("t")) inV=true;
                    } else if(ev==XmlPullParser.TEXT&&inV&&val!=null) val.append(x.getText());
                    else if(ev==XmlPullParser.END_TAG){ String tn=x.getName();
                        if(tn.equals("v")||tn.equals("t")) inV=false;
                        else if(tn.equals("c")&&row!=null){ int col=colIndex(ref); String v=val==null?"":val.toString();
                            if("s".equals(type)){ try{ v=shared.get(Integer.parseInt(v.trim())); }catch(Exception ex){} }
                            else if(type==null||"n".equals(type)) v=fmtNumeric(v);
                            row.put(col,v); maxCol=Math.max(maxCol,col+1); }
                        else if(tn.equals("row")&&row!=null){ String[] r=new String[Math.max(maxCol,1)];
                            Arrays.fill(r,""); for(Map.Entry<Integer,String> en:row.entrySet()) if(en.getKey()<r.length) r[en.getKey()]=en.getValue();
                            curRows.add(r); row=null; if(curRows.size()>=20000) break; } } } }
            // pad rows
            for(int i=0;i<curRows.size();i++) if(curRows.get(i).length<maxCol) curRows.set(i,Arrays.copyOf(curRows.get(i),maxCol));
            curCols=new ArrayList<>(); if(!curRows.isEmpty()){ curCols.addAll(Arrays.asList(curRows.remove(0))); }
            while(curCols.size()<maxCol) curCols.add("列"+(curCols.size()+1));
            shown=pageSize(); runOnUiThread(this::showData);
        }catch(Exception e){ err(e);} }).start();
    }
    int colIndex(String ref){ if(ref==null) return 0; int c=0; for(char ch:ref.toCharArray()){ if(Character.isLetter(ch)) c=c*26+(Character.toUpperCase(ch)-'A'+1); else break; } return Math.max(0,c-1); }
    void openCsv(File f,String name) throws Exception {
        List<String[]> rows=new ArrayList<>();
        try(BufferedReader r=new BufferedReader(new InputStreamReader(new FileInputStream(f),"UTF-8"))){ String line;
            while((line=r.readLine())!=null&&rows.size()<20000) rows.add(splitCsv(line)); }
        setGrid(name,rows);
    }
    String[] splitCsv(String line){ List<String> out=new ArrayList<>(); StringBuilder cur=new StringBuilder(); boolean q=false;
        for(int i=0;i<line.length();i++){ char c=line.charAt(i);
            if(q){ if(c=='"'){ if(i+1<line.length()&&line.charAt(i+1)=='"'){cur.append('"');i++;} else q=false; } else cur.append(c); }
            else if(c=='"') q=true; else if(c==','){ out.add(cur.toString()); cur.setLength(0); } else cur.append(c); }
        out.add(cur.toString()); return out.toArray(new String[0]); }
    void openXml(File f,String name) throws Exception {
        // 通用 XML：把重复的记录元素当行，子元素/属性当列
        List<Map<String,String>> recs=new ArrayList<>(); LinkedHashSet<String> cols=new LinkedHashSet<>();
        XmlPullParser x=Xml.newPullParser(); x.setInput(new FileInputStream(f),"UTF-8");
        Map<String,String> rec=null; String curTag=null; StringBuilder text=null; int depth=0,recDepth=-1; int ev;
        while((ev=x.next())!=XmlPullParser.END_DOCUMENT){
            if(ev==XmlPullParser.START_TAG){ depth++;
                if(depth==2){ rec=new LinkedHashMap<>(); recDepth=depth;
                    for(int i=0;i<x.getAttributeCount();i++){ rec.put(x.getAttributeName(i),x.getAttributeValue(i)); cols.add(x.getAttributeName(i)); } }
                curTag=x.getName(); text=new StringBuilder();
                if(rec!=null&&depth==recDepth+1) for(int i=0;i<x.getAttributeCount();i++){ rec.put(curTag+"@"+x.getAttributeName(i),x.getAttributeValue(i)); cols.add(curTag+"@"+x.getAttributeName(i)); }
            } else if(ev==XmlPullParser.TEXT&&text!=null) text.append(x.getText());
            else if(ev==XmlPullParser.END_TAG){ if(rec!=null&&depth==recDepth+1&&text!=null){ String v=text.toString().trim();
                    if(!v.isEmpty()){ rec.put(curTag,v); cols.add(curTag); } }
                if(depth==recDepth&&rec!=null){ recs.add(rec); rec=null; if(recs.size()>=20000) break; }
                depth--; } }
        List<String[]> rows=new ArrayList<>(); rows.add(cols.toArray(new String[0]));
        for(Map<String,String> r:recs){ String[] row=new String[cols.size()]; int i=0; for(String c:cols) row[i++]=r.getOrDefault(c,""); rows.add(row); }
        setGrid(name,rows);
    }
    void setGrid(String name,List<String[]> rows){ docTitle=name.replaceFirst("(?i)\\.(csv|xml)$","");
        backAction=null; curTable=name; curRows=new ArrayList<>(rows); curCols=new ArrayList<>();
        if(!curRows.isEmpty()) curCols.addAll(Arrays.asList(curRows.remove(0)));
        shown=pageSize(); runOnUiThread(this::showData);
    }
    void openDb(File f,String label){
        try{ if(db!=null) db.close();
            db=new DatabaseBuilder(f).setReadOnly(true).open();
            List<String> names=new ArrayList<>(db.getTableNames());
            names.sort((a,b2)->{ int ka=key(a),kb=key(b2); return ka!=kb?kb-ka:a.compareTo(b2); });
            List<String> lines=new ArrayList<>();
            for(String n:names){ try{ lines.add(n+"（"+db.getTable(n).getRowCount()+" 行）"); }catch(Exception e){ lines.add(n+"（行数未知）"); } }
            runOnUiThread(()->{ status.setText(label+"：共 "+names.size()+" 张表，清单相关表已置顶"); showTables(names,lines); });
        }catch(Exception e){ err(e); }
    }
    int key(String n){ int k=0; for(String w:KEYS) if(n.contains(w)) k++; return k; }
    void showTables(List<String> names,List<String> lines){ content.removeAllViews();
        backAction=()->showTables(names,lines);
        content.addView(sectionTitle("数据表"));
        for(int i=0;i<names.size();i++){ final String n=names.get(i);
            content.addView(card(lines.get(i),"",v->loadTable(n))); }
    }
    void loadTable(String name){ status.setText("正在读取 "+name+" …");
        new Thread(()->{ try{ Table tb=db.getTable(name); curTable=name; curCols=new ArrayList<>(); curRows=new ArrayList<>();
            for(Column c:tb.getColumns()) curCols.add(c.getName());
            for(Row r:tb){ String[] row=new String[curCols.size()];
                for(int i=0;i<curCols.size();i++){ row[i]=fmtCell(r.get(curCols.get(i))); }
                curRows.add(row); if(curRows.size()>=20000) break; }
            shown=pageSize(); runOnUiThread(this::showData);
        }catch(Exception e){ err(e);} }).start();
    }
    void showData(){ tableScale=1f; content.removeAllViews();
        if(scrollView!=null) scrollView.post(()->scrollView.scrollTo(0,0));
        TextView h=tv(curTable,18,C_TEXT,true); h.setPadding(dp(2),dp(16),0,dp(2)); content.addView(h);
        TextView meta=tv(curRows.size()+" 行 × "+curCols.size()+" 列",13,C_MUTED,false);
        meta.setPadding(dp(2),0,0,dp(4)); content.addView(meta);
        if(backAction!=null){ Button back=secondaryBtn("← 返回报表列表"); back.setLayoutParams(lp(-1,-2,6));
            final Runnable ba=backAction; back.setOnClickListener(v->ba.run()); content.addView(back); }
        search=new EditText(this); search.setHint("搜索过滤当前表"); search.setTextSize(15);
        search.setBackground(bg(C_CARD,10,1,C_BORDER)); search.setPadding(dp(14),dp(10),dp(14),dp(10));
        search.setLayoutParams(lp(-1,-2,10)); content.addView(search);
        LinearLayout expRow=new LinearLayout(this); expRow.setOrientation(LinearLayout.HORIZONTAL);
        expRow.setLayoutParams(lp(-1,-2,10));
        Button exp=primaryBtn("导出 CSV"); exp.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1f));
        exp.setOnClickListener(v->{ Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT); i.setType("text/csv");
            i.putExtra(Intent.EXTRA_TITLE,curTable+".csv"); startActivityForResult(i,2); });
        Button expPdf=primaryBtn("导出 PDF"); LinearLayout.LayoutParams pdfLp=new LinearLayout.LayoutParams(0,-2,1f);
        pdfLp.leftMargin=dp(10); expPdf.setLayoutParams(pdfLp);
        expPdf.setOnClickListener(v->{ Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT); i.setType("application/pdf");
            i.putExtra(Intent.EXTRA_TITLE,PdfExport.safeFileName((docTitle.isEmpty()?"":docTitle+"-")+curTable)+".pdf");
            startActivityForResult(i,3); });
        expRow.addView(exp); expRow.addView(expPdf); content.addView(expRow);
        LinearLayout gridHolder=new LinearLayout(this); gridHolder.setOrientation(LinearLayout.VERTICAL); content.addView(gridHolder);
        Runnable render=()->renderGrid(gridHolder);
        search.addTextChangedListener(new TextWatcher(){ public void afterTextChanged(Editable e){render.run();}
            public void beforeTextChanged(CharSequence s,int a,int b,int c){} public void onTextChanged(CharSequence s,int a,int b,int c){} });
        render.run();
    }
    void renderGrid(LinearLayout holder){ holder.removeAllViews();
        String q=search==null?"":search.getText().toString().trim().toLowerCase();
        List<String[]> rows=new ArrayList<>();
        for(String[] r:curRows){ if(q.isEmpty()){rows.add(r);continue;} for(String c:r) if(c.toLowerCase().contains(q)){rows.add(r);break;} }
        TextView info=new TextView(this); info.setText("显示 "+Math.min(shown,rows.size())+" / "+rows.size()+" 行"); holder.addView(info);
        zoomLabel=tv(zoomHint(),12,C_MUTED,false); zoomLabel.setPadding(dp(2),dp(2),0,dp(4)); holder.addView(zoomLabel);
        TableLayout tl=new TableLayout(this);
        tl.setBackgroundColor(C_CARD);
        tl.addView(makeRow(curCols.toArray(new String[0]),true,0));
        tl.addView(divider());
        for(int i=0;i<Math.min(shown,rows.size());i++){ tl.addView(makeRow(rows.get(i),false,i)); tl.addView(divider()); }
        // 双指缩放容器：缩放表格内容，横向靠本容器滚动、纵向靠外层页面滚动平移
        FrameLayout wrap=new FrameLayout(this); wrap.addView(tl);
        ZoomScrollView hs=new ZoomScrollView(this,tl,wrap);
        hs.setBackgroundColor(C_CARD); hs.addView(wrap); holder.addView(hs);
        hs.post(()->hs.applyScale(tableScale,0,0));
        if(rows.size()>shown){ Button more=new Button(this); more.setText("加载更多"); more.setOnClickListener(v->{shown+=pageSize(); renderGrid(holder);}); holder.addView(more); }
    }
    String zoomHint(){ return "缩放 "+Math.round(tableScale*100)+"%（双指捏合缩放 30%–200%，双击恢复 100%）"; }
    // 表格双指缩放：ScaleGestureDetector 缩放 TableLayout（pivot 左上角），
    // 外层 wrap 按缩放后尺寸占位，横向滚动在本容器、纵向滚动在外层页面，
    // 缩放后单指拖动即可平移查看；双指时锁定手势不与滚动冲突。
    class ZoomScrollView extends HorizontalScrollView {
        final View table; final FrameLayout wrap; final ScaleGestureDetector scaler; final GestureDetector taps;
        boolean pinching=false; int baseW=0,baseH=0; // 表格未缩放的自然尺寸，只测一次
        // 自然尺寸测量：UNSPECIFIED 不受父容器约束，避免缩小后宽度被压、逐帧复利收缩
        void ensureBase(){ if(baseW>0) return;
            int un=View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED);
            table.measure(un,un); baseW=table.getMeasuredWidth(); baseH=table.getMeasuredHeight();
            // 表格固定为自然尺寸，缩放只靠 scale 变换，不参与重新测量
            table.setLayoutParams(new FrameLayout.LayoutParams(baseW,baseH));
            wrap.setClipChildren(false); setClipChildren(false); }
        ZoomScrollView(Context c,View table,FrameLayout wrap){ super(c); this.table=table; this.wrap=wrap;
            scaler=new ScaleGestureDetector(c,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
                public boolean onScaleBegin(ScaleGestureDetector d){ pinching=true;
                    if(getParent()!=null) getParent().requestDisallowInterceptTouchEvent(true); return true; }
                public boolean onScale(ScaleGestureDetector d){
                    float ns=Math.max(0.3f,Math.min(2f,tableScale*d.getScaleFactor()));
                    applyScale(ns,d.getFocusX(),d.getFocusY()); return true; }
                public void onScaleEnd(ScaleGestureDetector d){ pinching=false; }
            });
            taps=new GestureDetector(c,new GestureDetector.SimpleOnGestureListener(){
                public boolean onDoubleTap(MotionEvent e){ applyScale(1f,e.getX(),e.getY()); return true; }
            });
        }
        void applyScale(float ns,float focusX,float focusY){
            ensureBase();
            float old=tableScale; tableScale=ns;
            table.setPivotX(0); table.setPivotY(0);
            table.setScaleX(ns); table.setScaleY(ns);
            if(baseW>0&&baseH>0){ // 占位尺寸=自然尺寸×缩放，宽高同步更新并重新布局
                wrap.setLayoutParams(new FrameLayout.LayoutParams(
                    Math.round(baseW*ns),Math.round(baseH*ns)));
                wrap.requestLayout(); requestLayout();
                if(scrollView!=null) scrollView.requestLayout(); }
            if(old!=ns&&focusX>0){ // 仅横向保持捏合中心不跳；纵向不补偿，避免整页被顶走藏起内容
                int newScrollX=Math.round((getScrollX()+focusX)/old*ns-focusX);
                post(()->scrollTo(Math.max(0,newScrollX),0));
            }
            if(zoomLabel!=null) zoomLabel.setText(zoomHint());
        }
        public boolean onInterceptTouchEvent(MotionEvent e){
            if(e.getPointerCount()>=2){ if(getParent()!=null)
                getParent().requestDisallowInterceptTouchEvent(true); return true; }
            return super.onInterceptTouchEvent(e);
        }
        public boolean onTouchEvent(MotionEvent e){
            taps.onTouchEvent(e); scaler.onTouchEvent(e);
            if(pinching||e.getPointerCount()>=2){
                if(getParent()!=null) getParent().requestDisallowInterceptTouchEvent(true);
                return true; }
            if(e.getActionMasked()==MotionEvent.ACTION_UP||e.getActionMasked()==MotionEvent.ACTION_CANCEL){
                if(getParent()!=null) getParent().requestDisallowInterceptTouchEvent(false); }
            return super.onTouchEvent(e);
        }
    }
    View divider(){ View v=new View(this); v.setBackgroundColor(C_DIVIDER);
        v.setLayoutParams(new TableLayout.LayoutParams(-1,Math.max(1,dp(1)))); return v; }
    TableRow makeRow(String[] cells,boolean head,int idx){ TableRow tr=new TableRow(this);
        String joined=head?"":String.join(" ",cells);
        boolean total=!head&&(joined.contains("合计")||joined.contains("小计")||joined.contains("整个工程"));
        boolean emph=!head&&!total&&cells.length>2&&(cells[1]==null||cells[1].trim().isEmpty())
            &&cells[2]!=null&&!cells[2].trim().isEmpty()&&(cells.length<6||cells[5]==null||cells[5].trim().isEmpty());
        int rowBg=head?C_PRIMARY:total?C_TOTAL:emph?C_EMPH:(idx%2==0?C_CARD:C_ZEBRA);
        tr.setBackgroundColor(rowBg);
        for(String c:cells){ TextView tv=new TextView(this); tv.setText(c==null?"":c);
            tv.setPadding(dp(10),dp(7),dp(10),dp(7)); tv.setMaxWidth(dp(300)); tv.setMaxLines(4);
            tv.setEllipsize(android.text.TextUtils.TruncateAt.END); tv.setTextSize(14);
            tv.setBackgroundColor(rowBg);
            if(head){ tv.setTypeface(null,Typeface.BOLD); tv.setTextColor(0xFFFFFFFF); }
            else{ tv.setTextColor(C_TEXT); if(total||emph) tv.setTypeface(null,Typeface.BOLD);
                if(c!=null&&c.trim().matches("-?[0-9][0-9,]*\\.?[0-9]*")) tv.setGravity(Gravity.RIGHT); }
            tr.addView(tv); }
        return tr; }
    void exportPdf(Uri u){ final String title=docTitle, table=curTable;
        final List<String> cols=new ArrayList<>(curCols); final List<String[]> rows=new ArrayList<>(curRows);
        Toast.makeText(this,"正在生成 PDF …",Toast.LENGTH_SHORT).show();
        new Thread(()->{ try(OutputStream out=getContentResolver().openOutputStream(u)){
            PdfExport.write(out,title,table,cols,rows);
            runOnUiThread(()->new AlertDialog.Builder(this).setTitle("PDF 已导出")
                .setMessage(table+"（"+rows.size()+" 行）已保存。")
                .setPositiveButton("打开",(d,w)->{ try{ Intent i=new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(u,"application/pdf");
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); startActivity(i);
                }catch(Exception e){ Toast.makeText(this,"没有可打开 PDF 的应用",Toast.LENGTH_LONG).show(); } })
                .setNegativeButton("关闭",null).show());
        }catch(Exception e){ err(e);} }).start(); }
    void exportCsv(Uri u){ new Thread(()->{ try(OutputStream out=getContentResolver().openOutputStream(u);
            BufferedWriter w=new BufferedWriter(new OutputStreamWriter(out,"UTF-8"))){
            w.write("\uFEFF"); w.write(csvLine(curCols.toArray(new String[0])));
            for(String[] r:curRows) w.write(csvLine(r));
            runOnUiThread(()->Toast.makeText(this,"CSV 已导出",Toast.LENGTH_LONG).show());
        }catch(Exception e){ err(e);} }).start(); }
    String csvLine(String[] cells){ StringBuilder sb=new StringBuilder();
        for(int i=0;i<cells.length;i++){ if(i>0)sb.append(','); sb.append('"').append(cells[i].replace("\"","\"\"")).append('"'); }
        return sb.append('\n').toString(); }
    void err(Exception e){ String m=String.valueOf(e.getMessage());
        String tip=m.toLowerCase().contains("password")||m.toLowerCase().contains("encrypt")?"文件可能有口令加密，本查看器打不开。":
            (m.contains("斯维尔")||m.contains("不是"))?m:
            "打不开：文件可能已损坏、格式不支持或有口令。";
        runOnUiThread(()->{ status.setText(tip+"\n"+e.getClass().getSimpleName()+": "+m);
            Toast.makeText(this,tip,Toast.LENGTH_LONG).show(); }); }
}
