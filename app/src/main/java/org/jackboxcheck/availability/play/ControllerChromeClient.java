package org.jackboxcheck.availability.play;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.webkit.*;
import java.util.ArrayList;
import java.util.List;
import org.jackboxcheck.availability.core.ControllerPolicy;

/** Grants only explicitly approved resources to the selected controller origin. */
final class ControllerChromeClient extends WebChromeClient {
    static final int MEDIA=4701, FILE=4702;
    private final PlayActivity activity;
    private PermissionRequest pending;
    private AlertDialog prompt;
    private ValueCallback<Uri[]> file;
    private AlertDialog filePrompt;
    private String[] resources;
    private boolean systemMedia,systemFile;

    ControllerChromeClient(PlayActivity activity) { this.activity=activity; }

    private boolean current(PermissionRequest request) {
        return request!=null && activity.canAcceptSiteRequests() &&
                ControllerPolicy.trustedOrigin(activity.controller(),request.getOrigin().toString());
    }
    @Override public void onPermissionRequest(PermissionRequest request) {
        activity.runOnUiThread(() -> askPermission(request));
    }
    private void askPermission(PermissionRequest request) {
        if (pending!=null || !current(request)) { request.deny(); return; }
        List<String> permissions=new ArrayList<>();
        List<String> labels=new ArrayList<>();
        for(String resource:request.getResources()) {
            String permission,label;
            if(PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)) {
                permission=Manifest.permission.CAMERA; label="камера";
            } else if(PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) {
                permission=Manifest.permission.RECORD_AUDIO; label="микрофон";
            } else { request.deny(); return; }
            if(!labels.contains(label))labels.add(label);
            if(activity.checkSelfPermission(permission)!=PackageManager.PERMISSION_GRANTED && !permissions.contains(permission))
                permissions.add(permission);
        }
        if(labels.isEmpty()){request.deny();return;}
        pending=request; resources=request.getResources().clone();
        prompt=new AlertDialog.Builder(activity).setTitle("Разрешение сайта")
            .setMessage(activity.controller().host+" запрашивает: "+String.join(", ",labels)+". Разрешить для текущего игрового сеанса?")
            .setNegativeButton("Отказать",(d,w)->denyPending())
            .setPositiveButton("Разрешить",(d,w)->{
                prompt=null;
                if(pending!=request || !current(request)) {denyPending();return;}
                if(permissions.isEmpty()) grantPending();
                else try {systemMedia=true;activity.requestPermissions(permissions.toArray(new String[0]),MEDIA);}
                catch(RuntimeException e){denyPending();}
            }).setOnCancelListener(d->denyPending()).create();
        prompt.show();
    }
    @Override public void onPermissionRequestCanceled(PermissionRequest request) {
        activity.runOnUiThread(()->{
            if(pending==request){pending=null;resources=null;systemMedia=false;dismissPrompt();}
        });
    }
    void mediaResult() { systemMedia=false;grantPending(); }
    private void grantPending() {
        PermissionRequest request=pending; String[] grant=resources;
        if(!current(request) || grant==null){denyPending();return;}
        for(String resource:grant) {
            String permission=PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)?Manifest.permission.CAMERA:Manifest.permission.RECORD_AUDIO;
            if(activity.checkSelfPermission(permission)!=PackageManager.PERMISSION_GRANTED){denyPending();return;}
        }
        pending=null;resources=null;dismissPrompt();request.grant(grant);
    }
    private void dismissPrompt(){AlertDialog d=prompt;prompt=null;if(d!=null)d.dismiss();}
    private void denyPending() {
        PermissionRequest request=pending;pending=null;resources=null;systemMedia=false;dismissPrompt();
        if(request!=null)request.deny();
    }
    @Override public void onGeolocationPermissionsShowPrompt(String origin,GeolocationPermissions.Callback callback) {
        callback.invoke(origin,false,false);
    }
    @Override public boolean onShowFileChooser(WebView view,ValueCallback<Uri[]> callback,FileChooserParams params) {
        if(!activity.canAcceptSiteRequests() || !ControllerPolicy.trusted(activity.controller(),view.getUrl()) ||
                params.getMode()!=FileChooserParams.MODE_OPEN || file!=null) {
            callback.onReceiveValue(null);return true;
        }
        file=callback;
        filePrompt=new AlertDialog.Builder(activity).setTitle("Выбрать файл")
            .setMessage("Выбранный файл будет передан сайту "+activity.controller().host+".")
            .setNegativeButton("Отмена",(d,w)->cancelFile())
            .setPositiveButton("Выбрать",(d,w)->{
                filePrompt=null;
                if(!activity.canAcceptSiteRequests() || file!=callback){cancelFile();return;}
                Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
                String[] types=params.getAcceptTypes();
                String mime=types!=null && types.length==1 && types[0].matches("[a-zA-Z0-9.+-]+/[a-zA-Z0-9.+*-]+")?types[0]:"*/*";
                pick.setType(mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try {systemFile=true;activity.startActivityForResult(pick,FILE);}catch(RuntimeException e){cancelFile();}
            }).setOnCancelListener(d->cancelFile()).create();
        filePrompt.show();return true;
    }
    void fileResult(int result,Intent data) {
        ValueCallback<Uri[]> callback=file;file=null;systemFile=false;
        if(callback==null)return;
        Uri uri=result==Activity.RESULT_OK && data!=null && data.getClipData()==null?data.getData():null;
        callback.onReceiveValue(uri!=null && "content".equals(uri.getScheme()) &&
                activity.canAcceptSiteRequests()?new Uri[]{uri}:null);
    }
    private void cancelFile(){
        ValueCallback<Uri[]> callback=file;file=null;systemFile=false;
        AlertDialog d=filePrompt;filePrompt=null;if(d!=null)d.dismiss();
        if(callback!=null)callback.onReceiveValue(null);
    }
    void cancelRequests(){denyPending();cancelFile();}
    void onBackground(){if(!systemMedia)denyPending();if(!systemFile)cancelFile();}
    // Moving to a system permission or file picker can pause the activity.
    // On unrelated navigation all outstanding requests are explicitly cancelled.
}
