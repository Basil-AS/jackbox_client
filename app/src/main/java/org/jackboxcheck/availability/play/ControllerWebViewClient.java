package org.jackboxcheck.availability.play;

import android.graphics.Bitmap;
import android.net.http.SslError;
import android.webkit.*;
import org.jackboxcheck.availability.core.ControllerPolicy;

final class ControllerWebViewClient extends WebViewClient {
    private final PlayActivity owner;
    ControllerWebViewClient(PlayActivity owner) { this.owner=owner; }

    @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        if(!owner.isCurrent(view))return true;
        String url=request.getUrl().toString();
        if (ControllerPolicy.trusted(owner.controller(),url)) return false;
        if (request.isForMainFrame()) {
            owner.blockedNavigation(url,request.hasGesture() && "GET".equals(request.getMethod()));
        }
        return true;
    }
    @Override public void onPageStarted(WebView view,String url,Bitmap favicon) {
        if(!owner.isCurrent(view))return;
        if (!ControllerPolicy.trusted(owner.controller(),url)) {
            view.stopLoading(); owner.blockedNavigation(url,false); return;
        }
        owner.pageStarted();
    }
    @Override public void onPageCommitVisible(WebView view,String url) {
        if (owner.isCurrent(view) && ControllerPolicy.trusted(owner.controller(),url)) owner.documentVisible();
    }
    @Override public void onPageFinished(WebView view,String url) {
        if (owner.isCurrent(view) && ControllerPolicy.trusted(owner.controller(),url)) owner.pageFinished();
    }
    @Override public void onReceivedError(WebView view,WebResourceRequest request,WebResourceError error) {
        if (!owner.isCurrent(view)||!request.isForMainFrame()) return;
        int code=error.getErrorCode();
        boolean transientError="GET".equals(request.getMethod()) && (code==ERROR_HOST_LOOKUP ||
                code==ERROR_CONNECT || code==ERROR_TIMEOUT || code==ERROR_IO);
        owner.pageError(transientError, "Не удалось загрузить контроллер");
    }
    @Override public void onReceivedHttpError(WebView view,WebResourceRequest request,WebResourceResponse response) {
        if (!owner.isCurrent(view)||!request.isForMainFrame()) return;
        int code=response.getStatusCode();
        boolean temporary="GET".equals(request.getMethod()) && (code==502 || code==503 || code==504);
        owner.pageError(temporary,code==429?"Слишком много запросов. Повторите вручную позже.":"Контроллер ответил HTTP "+code);
    }
    @Override public void onReceivedSslError(WebView view,SslErrorHandler handler,SslError error) {
        handler.cancel();
        if (owner.isCurrent(view) && (!owner.hasVisibleDocument() || java.util.Objects.equals(error.getUrl(),view.getUrl())))
            owner.pageError(false,"Ошибка сертификата. Соединение остановлено.");
    }
    @Override public boolean onRenderProcessGone(WebView view,RenderProcessGoneDetail detail) {
        owner.rendererGone(view); return true;
    }
    @android.annotation.TargetApi(27) @Override public void onSafeBrowsingHit(WebView view,WebResourceRequest request,int threatType,SafeBrowsingResponse callback) {
        callback.backToSafety(false);
        if(owner.isCurrent(view)&&request.isForMainFrame()) owner.pageError(false,"Небезопасный адрес заблокирован.");
    }
}
