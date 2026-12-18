package com.alfred.vexo;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;

import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewClientCompat;

import org.json.JSONObject;

import java.util.ArrayList;

public final class MainActivity extends Activity {
    private static final int MICROPHONE_PERMISSION_REQUEST = 41;
    private static final String APP_ASSET_HOST = "appassets.androidplatform.net";

    private WebView webView;
    private SpeechRecognizer speechRecognizer;
    private PermissionRequest pendingWebPermission;
    private String pendingRecognitionLanguage;
    private boolean permissionRequestInProgress;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);
        setContentView(webView);
        webView.setBackgroundColor(0xFF10151D);

        WebViewAssetLoader assetLoader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);

        webView.addJavascriptInterface(new NativeSpeechBridge(), "VexoNativeSpeech");
        webView.setWebViewClient(new WebViewClientCompat() {
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(
                    WebView view, WebResourceRequest request) {
                return assetLoader.shouldInterceptRequest(request.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (APP_ASSET_HOST.equals(uri.getHost())) {
                    return false;
                }
                if ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())) {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                }
                return true;
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest request) {
                runOnUiThread(() -> handleWebPermissionRequest(request));
            }
        });

        webView.loadUrl("https://" + APP_ASSET_HOST + "/assets/index.html");
    }

    private void handleWebPermissionRequest(PermissionRequest request) {
        if (!"https".equals(request.getOrigin().getScheme())
                || !APP_ASSET_HOST.equals(request.getOrigin().getHost())) {
            request.deny();
            return;
        }
        for (String resource : request.getResources()) {
            if (!PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) {
                request.deny();
                return;
            }
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            request.grant(new String[] { PermissionRequest.RESOURCE_AUDIO_CAPTURE });
            return;
        }
        pendingWebPermission = request;
        requestMicrophonePermission();
    }

    private void requestMicrophonePermission() {
        if (permissionRequestInProgress) {
            return;
        }
        permissionRequestInProgress = true;
        requestPermissions(
                new String[] { Manifest.permission.RECORD_AUDIO },
                MICROPHONE_PERMISSION_REQUEST);
    }

    private void startSpeechRecognition(String language) {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            evaluateSpeechCallback("__vexoSpeechError", "service-unavailable");
            evaluateSpeechEnd();
            return;
        }

        stopSpeechRecognition();
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
        speechRecognizer.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onReadyForSpeech(Bundle params) {
                evaluateSpeechCallback("__vexoSpeechStarted", "");
            }

            @Override
            public void onResults(Bundle results) {
                ArrayList<String> matches =
                        results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (matches != null && !matches.isEmpty()) {
                    evaluateSpeechCallback("__vexoSpeechResult", matches.get(0));
                }
                evaluateSpeechEnd();
                stopSpeechRecognition();
            }

            @Override
            public void onError(int error) {
                String message = error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                        ? "not-allowed"
                        : "recognition-error";
                evaluateSpeechCallback("__vexoSpeechError", message);
                evaluateSpeechEnd();
                stopSpeechRecognition();
            }

            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float rmsdB) {}
            @Override public void onBufferReceived(byte[] buffer) {}
            @Override public void onEndOfSpeech() {}
            @Override public void onPartialResults(Bundle partialResults) {}
            @Override public void onEvent(int eventType, Bundle params) {}
        });

        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, language);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
        speechRecognizer.startListening(intent);
    }

    private void stopSpeechRecognition() {
        if (speechRecognizer != null) {
            speechRecognizer.destroy();
            speechRecognizer = null;
        }
    }

    private void evaluateSpeechCallback(String callback, String value) {
        if (webView != null) {
            webView.evaluateJavascript(
                    "window." + callback + "(" + JSONObject.quote(value) + ")",
                    null);
        }
    }

    private void evaluateSpeechEnd() {
        if (webView != null) {
            webView.evaluateJavascript("window.__vexoSpeechEnded()", null);
        }
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != MICROPHONE_PERMISSION_REQUEST) {
            return;
        }

        permissionRequestInProgress = false;
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;

        if (pendingWebPermission != null) {
            if (granted) {
                pendingWebPermission.grant(
                        new String[] { PermissionRequest.RESOURCE_AUDIO_CAPTURE });
            } else {
                pendingWebPermission.deny();
            }
            pendingWebPermission = null;
        }

        if (pendingRecognitionLanguage != null) {
            String language = pendingRecognitionLanguage;
            pendingRecognitionLanguage = null;
            if (granted) {
                startSpeechRecognition(language);
            } else {
                evaluateSpeechCallback("__vexoSpeechError", "not-allowed");
                evaluateSpeechEnd();
            }
        }
    }

    @Override
    protected void onPause() {
        if (webView != null) {
            webView.evaluateJavascript("window.__vexoAppPause?.()", null);
        }
        stopSpeechRecognition();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.evaluateJavascript("window.__vexoAppResume?.()", null);
        }
    }

    @Override
    protected void onDestroy() {
        stopSpeechRecognition();
        if (webView != null) {
            webView.removeJavascriptInterface("VexoNativeSpeech");
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    private final class NativeSpeechBridge {
        @android.webkit.JavascriptInterface
        public void start(String language) {
            runOnUiThread(() -> {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        == PackageManager.PERMISSION_GRANTED) {
                    startSpeechRecognition(language);
                } else {
                    pendingRecognitionLanguage = language;
                    requestMicrophonePermission();
                }
            });
        }

        @android.webkit.JavascriptInterface
        public void stop() {
            runOnUiThread(MainActivity.this::stopSpeechRecognition);
        }
    }
}
