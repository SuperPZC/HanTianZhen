package cn.filmflow.lab;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.system.ErrnoException;
import android.system.Os;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;

/** Only validated files can replace the active model. No URI or file data enters logs. */
final class LsfgSettings {
    private LsfgSettings(){}
    private static volatile boolean importing;
    private static volatile String progress="";

    static File dll(Context context){
        return new File(context.getFilesDir(),"Lossless.dll");
    }
    private static File staging(Context context){
        return new File(context.getFilesDir(),".Lossless.dll.part");
    }
    private static SharedPreferences prefs(Context context){
        return context.getSharedPreferences("lsfg",Context.MODE_PRIVATE);
    }
    static boolean ready(Context context){
        long bytes=prefs(context).getLong("validatedBytes",0);
        return bytes>0 && dll(context).length()==bytes;
    }
    static boolean enabled(Context context){
        return prefs(context).getBoolean("selected",false)&&ready(context);
    }
    static boolean four(Context context){
        return enabled(context) && prefs(context).getBoolean("four",false);
    }
    static void select(Context context,boolean useLsfg,boolean four){
        if(importing || (useLsfg&&!ready(context)))return;
        prefs(context).edit().putBoolean("selected",useLsfg).putBoolean("four",four).apply();
    }
    private static void migrateFactor(Context context){
        SharedPreferences p=prefs(context);
        if(p.getInt("lsfgMultiplier",2)==4)
            p.edit().putInt("lsfgMultiplier",2).putInt("lsfgFlow",75).apply();
    }
    static int flowPercent(Context context){
        migrateFactor(context);
        SharedPreferences p=prefs(context);
        if(p.contains("prefer60")){
            SharedPreferences.Editor e=p.edit().remove("prefer60");
            if(p.getBoolean("prefer60",false)&&p.getInt("lsfgFlow",75)==75)e.putInt("lsfgFlow",60);
            e.apply();
        }
        int value=p.getInt(four(context)?"flow40":"lsfgFlow",50);
        if(value!=50 && value!=60 && value!=75){
            setFlowPercent(context,75);
            return 75;
        }
        return value;
    }
    static int multiplier(Context context){
        migrateFactor(context);
        if(four(context))return 2;
        int value=prefs(context).getInt("lsfgMultiplier",2);
        return value==3?3:2;
    }
    static void setMultiplier(Context context,int multiplier){
        if(!four(context)&&multiplier>=2 && multiplier<=3)
            prefs(context).edit().putInt("lsfgMultiplier",multiplier).apply();
    }
    static float flowScale(Context context){
        return flowPercent(context)/100f;
    }
    static void setFlowPercent(Context context,int value){
        if(value==50||value==60||value==75)
            prefs(context).edit().putInt(four(context)?"flow40":"lsfgFlow",value).apply();
    }

    static boolean importing(){return importing;}
    static String status(Context context){
        if(importing)return progress;
        SharedPreferences settings=prefs(context);
        if(settings.getBoolean("pending",false)){
            // The previous process ended before the worker reached its finally block.
            File part=staging(context);
            if(part.exists()&&!part.delete())SessionLog.event("lsfg_import stale_temp");
            return "上次导入中断，请重新选择文件。";
        }
        return settings.getString("error","");
    }
    static void importFile(Context context,Uri source){
        if(source==null)return;
        if(importing)return;
        Context app=context.getApplicationContext();
        progress="正在复制文件…";
        importing=true;
        new Thread(()->{
            File part=staging(app);
            SharedPreferences settings=prefs(app);
            String error="导入未完成，请重试。";
            try{
                settings.edit().putBoolean("pending",true).commit();
                try(InputStream input=app.getContentResolver().openInputStream(source);
                    FileOutputStream output=new FileOutputStream(part)){
                    if(input==null)throw new IOException("stream");
                    // Reject an accidentally selected movie without copying it.
                    if(input.read()!='M'||input.read()!='Z'){
                        error="请选择 Steam 版 Lossless Scaling 中的 Lossless.dll。";
                        SessionLog.event("lsfg_import invalid_signature");
                        return;
                    }
                    output.write('M');output.write('Z');
                    byte[] chunk=new byte[131072];
                    int count;
                    int total=2;
                    while((count=input.read(chunk))!=-1){
                        total+=count;
                        if(total>LsfgResources.MAX_BYTES){
                            error="文件超过 32 MiB，请检查是否选中了 Lossless.dll。";
                            return;
                        }
                        output.write(chunk,0,count);
                    }
                    output.getFD().sync();
                }
                if(!isDll(part)){
                    error="文件格式不正确，请从 Steam 的 Lossless Scaling 安装目录选择 Lossless.dll。";
                    SessionLog.event("lsfg_import invalid_pe");
                    return;
                }
                progress="正在本机验证 LSFG 3.1 着色器…";
                String issue=LsfgBridge.validate(part.getAbsolutePath());
                if(issue==null||!issue.isEmpty()){
                    error=issue==null?"模型验证未返回结果，请重试。":issue;
                    SessionLog.event("lsfg_import validation_failed");
                    return;
                }
                long bytes=part.length();
                // Same private directory, same filesystem. The previous working
                // file remains in place on copy, validation, or rename failure.
                Os.rename(part.getAbsolutePath(),dll(app).getAbsolutePath());
                settings.edit().remove("last40").putBoolean("selected",true).putBoolean("four",false).putLong("validatedBytes",bytes)
                    .putBoolean("pending",false).remove("error").commit();
                error="";
                SessionLog.event("lsfg_import validated");
            }catch(LinkageError e){
                error="当前设备无法加载 LSFG 原生组件，请使用独立算法。";
                SessionLog.error("lsfg_import library",e);
            }catch(IOException|ErrnoException|SecurityException e){
                error="文件读写失败，请检查文件访问权限与剩余存储空间。";
                SessionLog.error("lsfg_import file",e);
            }catch(RuntimeException|OutOfMemoryError e){
                error="本机验证失败，请检查文件版本或切换至独立算法。";
                SessionLog.error("lsfg_import validation",e);
            }finally{
                if(part.exists()&&!part.delete())SessionLog.event("lsfg_import cleanup_failed");
                if(!error.isEmpty())
                    settings.edit().putBoolean("pending",false).putString("error",error).apply();
                importing=false;
            }
        },"FilmFlow-Import").start();
    }
    private static boolean isDll(File file)throws IOException{
        try(RandomAccessFile in=new RandomAccessFile(file,"r")){
            if(in.length()<64||in.readUnsignedShort()!=0x4d5a)return false;
            in.seek(0x3c);
            long header=Integer.toUnsignedLong(Integer.reverseBytes(in.readInt()));
            if(header<64||header>in.length()-26)return false;
            in.seek(header);
            if(in.readInt()!=0x50450000)return false;
            in.seek(header+22);
            int flags=Short.reverseBytes(in.readShort())&0xffff;
            int magic=Short.reverseBytes(in.readShort())&0xffff;
            return (flags&0x2000)!=0 && (magic==0x10b||magic==0x20b);
        }
    }
}
