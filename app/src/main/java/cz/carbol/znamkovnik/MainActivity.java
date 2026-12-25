package cz.carbol.znamkovnik;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.provider.Settings;
import android.webkit.*;
import androidx.core.content.FileProvider;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import android.util.Base64;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

public class MainActivity extends Activity {
    private WebView web;
    private File cameraFile, pendingApk;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final String REPO = "carbik007/Znamkovnik";
    private static final String VERSION = "1.0.2";
    private static final int CAMERA=10, PICK=11, EXPORT=12, INSTALL_PERMISSION=13;
    private String exportText;
    private File transfer() { File f=new File(getCacheDir(),"transfer"); f.mkdirs(); return f; }
    private File media() { File f=new File(getFilesDir(),"media"); f.mkdirs(); return f; }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if(state!=null && state.getString("camera")!=null) cameraFile=new File(state.getString("camera"));
        web=new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(true);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setAllowFileAccessFromFileURLs(false);
        web.getSettings().setAllowUniversalAccessFromFileURLs(false);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r){ return true; }
        });
        web.addJavascriptInterface(new Bridge(),"Native");
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
    }
    @Override protected void onSaveInstanceState(Bundle s){super.onSaveInstanceState(s);if(cameraFile!=null)s.putString("camera",cameraFile.getAbsolutePath());}
    private void js(String fn,String value){runOnUiThread(()->web.evaluateJavascript("window."+fn+"("+JSONObject.quote(value)+")",null));}
    private void error(String msg){js("nativeError",msg);}
    private Uri shared(File f){return FileProvider.getUriForFile(this,getPackageName()+".files",f);}
    private void capture(){
        try{
            cameraFile=File.createTempFile("photo-", ".jpg", transfer());
            Uri uri=shared(cameraFile);
            Intent i=new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT,uri);
            i.setClipData(ClipData.newRawUri("photo",uri));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            startActivityForResult(i,CAMERA);
        }catch(Exception e){error("Fotoaparát není dostupný: "+e.getMessage());}
    }
    private void pick(){Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("image/*");i.addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,PICK);}
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==INSTALL_PERMISSION){if(getPackageManager().canRequestPackageInstalls() && pendingApk!=null)install(pendingApk);return;}
        if(result!=RESULT_OK)return;
        if(request==EXPORT && data!=null){try(OutputStream out=getContentResolver().openOutputStream(data.getData())){out.write(exportText.getBytes(StandardCharsets.UTF_8));js("nativeNotice","Export uložen.");}catch(Exception e){error("Export se nepodařil.");}return;}
        if(request==CAMERA || request==PICK){
            final Uri uri=request==CAMERA && cameraFile!=null?Uri.fromFile(cameraFile):data==null?null:data.getData();
            if(uri==null)return;
            worker.execute(()->{try{
                String id=UUID.randomUUID().toString()+".jpg";
                File original=new File(media(),id+".original");
                try(InputStream in=getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(original)){copy(in,out,80L*1024*1024);}
                ImageDecoder.Source source=ImageDecoder.createSource(original);
                Bitmap b=ImageDecoder.decodeBitmap(source,(decoder,info,src)->{
                    int w=info.getSize().getWidth(),h=info.getSize().getHeight();float scale=Math.min(1f,3600f/Math.max(w,h));
                    decoder.setTargetSize(Math.max(1,(int)(w*scale)),Math.max(1,(int)(h*scale)));decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
                File normalized=new File(media(),id);
                try(OutputStream out=new FileOutputStream(normalized)){b.compress(Bitmap.CompressFormat.JPEG,93,out);}
                b.recycle();
                js("photoReady",new JSONObject().put("id",id).put("data",image(id)).toString());
            }catch(Exception e){error("Fotografii nelze načíst: "+e.getMessage());}});
        }
    }
    private static void copy(InputStream in,OutputStream out,long limit)throws IOException{byte[] buf=new byte[32768];int n;long total=0;while((n=in.read(buf))!=-1){total+=n;if(total>limit)throw new IOException("Soubor je příliš velký");out.write(buf,0,n);}}
    private String image(String id)throws Exception{
        if(!id.matches("[A-Za-z0-9._-]+")||id.contains(".."))throw new IOException("Neplatný soubor");
        File f=new File(media(),id); if(!f.isFile())return "";
        return "data:image/jpeg;base64,"+Base64.encodeToString(java.nio.file.Files.readAllBytes(f.toPath()),Base64.NO_WRAP);
    }
    private File db(){return new File(getFilesDir(),"catalog.json");}
    private static final String API_ALIAS="znamkovnik_api_aes_v1";
    private SharedPreferences apiPrefs(){return getSharedPreferences("api_settings",MODE_PRIVATE);}
    private synchronized SecretKey apiSecretKey() throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
        if(ks.containsAlias(API_ALIAS))return (SecretKey)ks.getKey(API_ALIAS,null);
        KeyGenerator kg=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(API_ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).setRandomizedEncryptionRequired(true).build());
        return kg.generateKey();
    }
    private synchronized String apiKey() throws Exception {
        String blob=apiPrefs().getString("encrypted_key","");
        String iv=apiPrefs().getString("iv","");
        if(blob.isEmpty()||iv.isEmpty())return "";
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,apiSecretKey(),new GCMParameterSpec(128,Base64.decode(iv,Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(blob,Base64.NO_WRAP)),StandardCharsets.UTF_8);
    }
    private synchronized boolean saveApi(String key,String model) throws Exception {
        model=model.trim();
        if(model.isEmpty()||model.length()>100||!model.matches("[A-Za-z0-9._:-]+"))return false;
        SharedPreferences.Editor editor=apiPrefs().edit().putString("model",model);
        if(key!=null&&!key.trim().isEmpty()){
            key=key.trim();
            if(key.length()>4096||key.contains(" ")||key.contains("\n")||key.contains("\r"))return false;
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE,apiSecretKey());
            editor.putString("encrypted_key",Base64.encodeToString(cipher.doFinal(key.getBytes(StandardCharsets.UTF_8)),Base64.NO_WRAP));
            editor.putString("iv",Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP));
        }
        return editor.commit();
    }
    private synchronized boolean removeApi(){
        try{
            if(!apiPrefs().edit().remove("encrypted_key").remove("iv").commit())return false;
            KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
            if(ks.containsAlias(API_ALIAS))ks.deleteEntry(API_ALIAS);
            return true;
        }catch(Exception e){return false;}
    }
    private String apiConfig(){
        JSONObject o=new JSONObject();
        try{
            o.put("model",apiPrefs().getString("model","gpt-4.1-mini"));
            o.put("configured",!apiKey().isEmpty());
        }catch(Exception e){try{o.put("configured",false).put("keyError",true);}catch(Exception ignored){}}
        return o.toString();
    }
    private void testApi(){
        HttpURLConnection c=null;
        try{
            String key=apiKey();
            if(key.isEmpty())throw new IOException("Nejprve uložte API klíč.");
            String model=apiPrefs().getString("model","gpt-4.1-mini");
            JSONObject body=new JSONObject().put("model",model).put("messages",new JSONArray().put(new JSONObject().put("role","user").put("content","Reply with OK."))).put("max_completion_tokens",64);
            c=(HttpURLConnection)new URL("https://api.openai.com/v1/chat/completions").openConnection();
            c.setConnectTimeout(15000);c.setReadTimeout(60000);c.setRequestMethod("POST");c.setDoOutput(true);c.setRequestProperty("Authorization","Bearer "+key);c.setRequestProperty("Content-Type","application/json");
            try(OutputStream out=c.getOutputStream()){out.write(body.toString().getBytes(StandardCharsets.UTF_8));}
            int status=c.getResponseCode();
            if(status!=200)throw new IOException("HTTP "+status+" – ověřte klíč, model, oprávnění a kredit.");
            new JSONObject(read(c.getInputStream(),1024*1024)).getJSONArray("choices");
            js("apiTestResult","OK – připojení k API a vybranému modelu funguje.");
        }catch(Exception e){js("apiTestResult","Test se nezdařil: "+(e instanceof IOException?e.getMessage():"Zkontrolujte připojení a nastavení."));}
        finally{if(c!=null)c.disconnect();}
    }
    class Bridge {
        @JavascriptInterface public void camera(){runOnUiThread(()->capture());}
        @JavascriptInterface public void pickImage(){runOnUiThread(()->pick());}
        @JavascriptInterface public String load(){try{return db().exists()?new String(java.nio.file.Files.readAllBytes(db().toPath()),StandardCharsets.UTF_8):"[]";}catch(Exception e){return "[]";}}
        @JavascriptInterface public boolean save(String json){try{new JSONArray(json); File temp=new File(getFilesDir(),"catalog.tmp"); try(FileOutputStream out=new FileOutputStream(temp)){out.write(json.getBytes(StandardCharsets.UTF_8));out.getFD().sync();}return temp.renameTo(db());}catch(Exception e){return false;}}
        @JavascriptInterface public String imageData(String id){try{return image(id);}catch(Exception e){return "";}}
        @JavascriptInterface public String saveCrop(String base64){try{String id=UUID.randomUUID()+".jpg";byte[] bytes=Base64.decode(base64.substring(base64.indexOf(',')+1),Base64.DEFAULT);if(bytes.length>20*1024*1024)return "";try(OutputStream out=new FileOutputStream(new File(media(),id))){out.write(bytes);}return id;}catch(Exception e){return "";}}
        @JavascriptInterface public void exportCsv(String csv){exportText=csv;runOnUiThread(()->{Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.setType("text/csv");i.putExtra(Intent.EXTRA_TITLE,"znamkovnik.csv");startActivityForResult(i,EXPORT);});}
        @JavascriptInterface public String getApiConfig(){return apiConfig();}
        @JavascriptInterface public boolean saveApiConfig(String key,String model){try{return saveApi(key,model);}catch(Exception e){return false;}}
        @JavascriptInterface public boolean deleteApiKey(){return removeApi();}
        @JavascriptInterface public void testApiConnection(){worker.execute(()->testApi());}
        @JavascriptInterface public void recognize(String photoId){worker.execute(()->{
            try{ai(photoId,apiKey(),apiPrefs().getString("model","gpt-4.1-mini"));}
            catch(Exception e){error("Klíč nelze načíst. Zadejte jej znovu v Nastavení.");}
        });}
        @JavascriptInterface public void checkUpdate(boolean manual){worker.execute(()->check(manual));}
        @JavascriptInterface public String version(){return VERSION;}
    }
    private static String read(InputStream is,long max)throws Exception{try(InputStream in=is;ByteArrayOutputStream out=new ByteArrayOutputStream()){copy(in,out,max);return out.toString("UTF-8");}}
    private void ai(String photoId,String key,String model){
        try{
            if(key.isEmpty())throw new IOException("Zadejte vlastní API klíč.");
            js("aiProgress","Připravuji fotografii pro odeslání…");
            String image=image(photoId);
            if(image.isEmpty())throw new IOException("Fotografii se nepodařilo načíst.");
            JSONArray content=new JSONArray().put(new JSONObject().put("type","text").put("text","Analyze this postage stamp album photo. Return JSON object {stamps:[{x,y,w,h,title,country,year,face,series,cancelled,quantity,notes,confidence}]} only. Coordinates are normalized 0..1000 relative to the entire original displayed image; x,y top left, w,h extent. Detect visible stamps individually, preserve attached sheet margins in bounds, do not invent hidden stamps. Quantity only count visible identifiable copies; if unknown use 1 and explain uncertainty. Use Czech for country/title/notes. Unknown fields empty. confidence string high/medium/low. No guessed catalog numbers."))
                .put(new JSONObject().put("type","image_url").put("image_url",new JSONObject().put("url",image).put("detail","high")));
            JSONObject body=new JSONObject().put("model",model).put("messages",new JSONArray().put(new JSONObject().put("role","user").put("content",content))).put("response_format",new JSONObject().put("type","json_object")).put("max_completion_tokens",7000);
            HttpURLConnection c=(HttpURLConnection)new URL("https://api.openai.com/v1/chat/completions").openConnection();
            c.setConnectTimeout(20000);c.setReadTimeout(180000);c.setRequestMethod("POST");c.setDoOutput(true);c.setRequestProperty("Authorization","Bearer "+key);c.setRequestProperty("Content-Type","application/json");
            js("aiProgress","Odesílám fotografii do OpenAI…");
            try(OutputStream out=c.getOutputStream()){out.write(body.toString().getBytes(StandardCharsets.UTF_8));}
            js("aiProgress","AI analyzuje stránku alba. Může to trvat několik minut…");
            int status=c.getResponseCode();
            if(status!=200){
                c.disconnect();
                String reason=status==401?"Neplatný API klíč.":status==403?"Klíč nemá potřebné oprávnění.":status==429?"Překročen limit nebo chybí kredit API.":status==404?"Vybraný model není dostupný.":status==400?"Požadavek byl odmítnut. Zkontrolujte vybraný model.":"Zkuste znovu za chvíli.";
                throw new IOException("HTTP "+status+" – "+reason);
            }
            js("aiProgress","Zpracovávám nalezené známky…");
            JSONObject response=new JSONObject(read(c.getInputStream(),4*1024*1024));c.disconnect();
            String result=response.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
            new JSONObject(result).getJSONArray("stamps");js("aiReady",result);
        }catch(java.net.SocketTimeoutException e){error("Rozpoznávání AI: vypršel časový limit. Zkuste znovu, případně použijte menší fotografii.");}
        catch(Exception e){error("Rozpoznávání AI: "+(e.getMessage()==null?"Neznámá chyba":e.getMessage()));}
    }
    private static int versionCode(String tag){
        try{String[] a=tag.replaceFirst("^v","").split("\\.");if(a.length!=3)return -1;int major=Integer.parseInt(a[0]),minor=Integer.parseInt(a[1]),patch=Integer.parseInt(a[2]);if(major<0||minor<0||patch<0||minor>9||patch>9)return -1;return major*100+minor*10+patch;}catch(Exception e){return -1;}
    }
    private void check(boolean manual){
        try{
            HttpURLConnection c=(HttpURLConnection)new URL("https://api.github.com/repos/"+REPO+"/releases/latest").openConnection();c.setConnectTimeout(15000);c.setReadTimeout(15000);c.setRequestProperty("Accept","application/vnd.github+json");c.setRequestProperty("User-Agent","Znamkovnik");
            if(c.getResponseCode()!=200){c.disconnect();if(manual)error("Zatím není dostupná veřejná verze na GitHubu.");return;}
            JSONObject release=new JSONObject(read(c.getInputStream(),1024*1024));c.disconnect();
            String tag=release.getString("tag_name");
            if(versionCode(tag)<=versionCode(VERSION)){if(manual)js("nativeNotice","Používáte aktuální verzi.");return;}
            JSONArray assets=release.getJSONArray("assets");String url=null;
            for(int i=0;i<assets.length();i++){JSONObject a=assets.getJSONObject(i);if(a.getString("name").equals("Znamkovnik.apk"))url=a.getString("browser_download_url");}
            if(url==null||!url.startsWith("https://github.com/"+REPO+"/releases/download/")){if(manual)error("Vydání neobsahuje instalační APK.");return;}
            final String download=url;
            runOnUiThread(()->new AlertDialog.Builder(this).setTitle("Nová verze "+tag).setMessage("Stáhnout aktualizaci? Následně Android požádá o potvrzení instalace. Sbírka zůstane zachována.").setNegativeButton("Později",null).setPositiveButton("Stáhnout",(d,w)->worker.execute(()->downloadUpdate(download))).show());
        }catch(Exception e){if(manual)error("Aktualizaci nelze ověřit: "+e.getMessage());}
    }
    private void downloadUpdate(String url){
        try{
            js("nativeNotice","Stahuji aktualizaci…");
            File apk=new File(transfer(),"Znamkovnik.apk");
            HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();c.setConnectTimeout(20000);c.setReadTimeout(60000);
            try(InputStream in=c.getInputStream();OutputStream out=new FileOutputStream(apk)){copy(in,out,150L*1024*1024);}c.disconnect();
            PackageManager pm=getPackageManager();PackageInfo installed=pm.getPackageInfo(getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES), candidate=pm.getPackageArchiveInfo(apk.getAbsolutePath(),PackageManager.GET_SIGNING_CERTIFICATES);
            if(candidate==null||!getPackageName().equals(candidate.packageName)||candidate.getLongVersionCode()<=installed.getLongVersionCode()||!Arrays.equals(installed.signingInfo.getApkContentsSigners(),candidate.signingInfo.getApkContentsSigners()))throw new IOException("APK má jiný podpis, balíček nebo verzi.");
            pendingApk=apk;runOnUiThread(()->install(apk));
        }catch(Exception e){error("Aktualizace: "+e.getMessage());}
    }
    private void install(File apk){
        if(!getPackageManager().canRequestPackageInstalls()){startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+getPackageName())),INSTALL_PERMISSION);return;}
        Intent i=new Intent(Intent.ACTION_VIEW);i.setDataAndType(shared(apk),"application/vnd.android.package-archive");i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivity(i);
    }
}
