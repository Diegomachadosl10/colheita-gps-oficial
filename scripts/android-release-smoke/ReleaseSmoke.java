package com.dmagro.operacional.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.Signature;
import android.os.Build;
import android.os.Bundle;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Platform-only probe: never signs in, contacts Firebase or touches another app's files. */
public final class ReleaseSmoke extends Instrumentation {
    private Bundle arguments;
    @Override public void onCreate(Bundle args) {super.onCreate(args);arguments=args;start();}
    private void ensure(boolean value,String message) {if(!value)throw new AssertionError(message);}
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            Context context=getTargetContext();String target=context.getPackageName();
            ensure("com.dmagro.operacional".equals(target),"Unexpected app identity");
            PackageInfo info=context.getPackageManager().getPackageInfo(target,Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES);
            ensure((info.applicationInfo.flags&ApplicationInfo.FLAG_DEBUGGABLE)==0,"A debug APK is not a release");
            ensure((info.applicationInfo.flags&ApplicationInfo.FLAG_TEST_ONLY)==0,"A test-only APK is not a release");
            Signature[] signatures=Build.VERSION.SDK_INT>=28?info.signingInfo.getApkContentsSigners():info.signatures;
            ensure(signatures.length==1,"Unexpected signer count");
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(signatures[0].toByteArray());StringBuilder hex=new StringBuilder();
            for(byte value:digest)hex.append(String.format(java.util.Locale.ROOT,"%02x",value&255));
            ensure("05bfba9113f17fd8e68e16936e8f0337183668c00b4f03cfdbf3a8091fc3b5bf".equals(hex.toString()),"Permanent signing certificate differs");
            ProviderInfo provider=context.getPackageManager().resolveContentProvider(target+".files",0);
            ensure(provider!=null&&!provider.exported&&provider.grantUriPermissions,"Share provider is not private");
            ensure(provider.applicationInfo.uid==context.getApplicationInfo().uid,"Share provider belongs to another app");
            String nonce=arguments.getString("nonce");ensure(nonce!=null&&nonce.length()>10,"Missing test nonce");
            SharedPreferences prefs=context.getSharedPreferences("professional_install_smoke",Context.MODE_PRIVATE);
            File directory=new File(context.getFilesDir(),"professional");ensure(directory.isDirectory()||directory.mkdirs(),"Cannot create local test directory");
            File file=new File(directory,"install-smoke.txt");
            if("seed".equals(arguments.getString("mode"))) {
                ensure(prefs.edit().putString("nonce",nonce).commit(),"Preferences not persisted");
                try(FileOutputStream stream=new FileOutputStream(file)){stream.write(nonce.getBytes(StandardCharsets.UTF_8));}
            } else {
                ensure(nonce.equals(prefs.getString("nonce",null)),"Reinstall lost preferences");
                ensure(file.isFile()&&file.length()==nonce.getBytes(StandardCharsets.UTF_8).length,"Reinstall lost local file");
                byte[] data=new byte[(int)file.length()];try(FileInputStream stream=new FileInputStream(file)){ensure(stream.read(data)==data.length,"Incomplete local file");}
                ensure(nonce.equals(new String(data,StandardCharsets.UTF_8)),"Local file changed during reinstall");
            }
            result.putString("dm_agro_result","PASS");result.putString("mode",arguments.getString("mode"));result.putString("version",info.versionName);
            finish(Activity.RESULT_OK,result);
        }catch(Throwable error){result.putString("dm_agro_result","FAIL");result.putString("error",error.getClass().getSimpleName()+": "+error.getMessage());finish(Activity.RESULT_CANCELED,result);}
    }
}
