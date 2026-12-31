package com.shoijet;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int AUDIO_PERMISSION_REQUEST_CODE = 1;

    private final List<PermissionRequest> pendingAudioRequests = new ArrayList<>();
    private final List<SpeechUtterance> queuedSpeech = new ArrayList<>();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private TextToSpeech textToSpeech;
    private boolean textToSpeechReady;
    private boolean textToSpeechInitializationFailed;
    private boolean audioPermissionRequestInProgress;

    private SpeechRecognizer nativeSpeechRecognizer;
    private boolean nativeRecognitionActive;
    private String activeRecognitionLanguage = "he-IL";
    private boolean pendingRecognitionStartAfterPermission;
    private boolean isActivityPaused = false;

    public boolean isPaused = true;
    public boolean isLabelSyncStopped = true;
    public boolean shouldReturnToMain = false;
    public boolean shouldShowMainButtonLabel = false;
    public boolean pendingAutoLoginToSecretariat = false;
    public boolean isInSecretariatPage = false;
    public boolean hasSubmittedAutoLogin = false;

    public View exitDialogTitleView;
    public LayoutInflater layoutInflater;
    private WebView webView;
    public static Button primaryNavButton, secondaryNavButton;

    public String currentNextPageLabel = "hola";
    public String savedUsername = "";
    public String savedPassword = "";

    public String lungPageUrl = "https://shoijet.rf.gd/index.html";
    public String secretariatUrl = "https://shoijet.rf.gd/bakashot.php";
    public String apkDownloadUrl = "https://shoijet.rf.gd/shjita.apk";

    public String lungLabel = "ריאה";
    public String secretariatLabel = "מזכירות";
    public String originalSecretariatUrl = secretariatUrl;
    public String originalSecretariatLabel = secretariatLabel;
    public String loadingLabel = "טעינה";
    public int backPressCount = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        setContentView(R.layout.activity_main);
        isInSecretariatPage = false;
        pendingAutoLoginToSecretariat = false;

        webView = (WebView) findViewById(R.id.webView1);
        webView.addJavascriptInterface(new JavascriptBridge(), "miapi");
        webView.addJavascriptInterface(new NativeSpeechHandler(), "nativeSpeech");
        webView.addJavascriptInterface(new NativeSpeechRecognitionHandler(), "nativeSpeechRecognition");
        webView.getSettings().setJavaScriptEnabled(true);
        webView.getSettings().setDomStorageEnabled(true);
        webView.getSettings().setMediaPlaybackRequiresUserGesture(false);

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> {
                    boolean requestsAudioCapture = false;
                    for (String resource : request.getResources()) {
                        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) {
                            requestsAudioCapture = true;
                        } else {
                            request.deny();
                            return;
                        }
                    }
                    if (!requestsAudioCapture) {
                        request.deny();
                        return;
                    }
                    Uri origin = request.getOrigin();
                    if (origin == null || !"https".equalsIgnoreCase(origin.getScheme())
                            || !Uri.parse(lungPageUrl).getHost().equalsIgnoreCase(origin.getHost())) {
                        request.deny();
                        return;
                    }
                    if (hasAudioPermission()) {
                        request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                    } else {
                        pendingAudioRequests.add(request);
                        requestAudioPermission();
                    }
                });
            }

            @Override
            public void onPermissionRequestCanceled(PermissionRequest request) {
                pendingAudioRequests.remove(request);
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                return super.onJsAlert(view, url, message, result);
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                installSpeechSynthesisFallback();
                installSpeechRecognitionFallback();

                String primaryLabel;
                String secondaryLabel;
                if (url.equals(lungPageUrl)) {
                    primaryLabel = secretariatLabel;
                    secondaryLabel = lungLabel;
                } else {
                    primaryLabel = lungLabel;
                    secondaryLabel = secretariatLabel;
                }

                currentNextPageLabel = primaryLabel;
                primaryNavButton.setEnabled(true);
                secondaryNavButton.setEnabled(true);
                primaryNavButton.setText(primaryLabel);
                secondaryNavButton.setText(secondaryLabel);

                if (pendingAutoLoginToSecretariat) {
                    pendingAutoLoginToSecretariat = false;
                    if (isInSecretariatPage && hasSubmittedAutoLogin) {
                        backPressCount = 0;
                    } else {
                        String loginScript = "javascript:ponusuario('" + savedUsername + "','" + savedPassword + "')";
                        webView.loadUrl(loginScript);
                        hasSubmittedAutoLogin = true;
                    }
                }
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                primaryNavButton.setEnabled(false);
                secondaryNavButton.setEnabled(false);
                primaryNavButton.setText("רק רגע...");
            }
        });

        currentNextPageLabel = secretariatLabel;
        primaryNavButton = (Button) findViewById(R.id.goBtn);
        secondaryNavButton = (Button) findViewById(R.id.goBtn2);
        primaryNavButton.setOnClickListener(onPrimaryNavClick);
        secondaryNavButton.setOnClickListener(onSecondaryNavClick);
        secondaryNavButton.setText(lungLabel);

        initializeTextToSpeech();
        if (!hasAudioPermission()) {
            requestAudioPermission();
        }
        webView.loadUrl(lungPageUrl);
    }

    private boolean hasAudioPermission() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void requestAudioPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && !hasAudioPermission() && !audioPermissionRequestInProgress) {
            audioPermissionRequestInProgress = true;
            requestPermissions(
                    new String[]{android.Manifest.permission.RECORD_AUDIO},
                    AUDIO_PERMISSION_REQUEST_CODE);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != AUDIO_PERMISSION_REQUEST_CODE) {
            return;
        }
        audioPermissionRequestInProgress = false;
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;

        List<PermissionRequest> requests = new ArrayList<>(pendingAudioRequests);
        pendingAudioRequests.clear();
        for (PermissionRequest request : requests) {
            if (granted) {
                request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
            } else {
                request.deny();
            }
        }

        if (pendingRecognitionStartAfterPermission) {
            pendingRecognitionStartAfterPermission = false;
            if (granted && !isActivityPaused) {
                startNativeSpeechRecognition(activeRecognitionLanguage);
            } else if (!granted) {
                dispatchRecognitionError("not-allowed");
            }
        }
    }

    private void initializeTextToSpeech() {
        textToSpeech = new TextToSpeech(this, status -> {
            if (status != TextToSpeech.SUCCESS) {
                textToSpeechInitializationFailed = true;
                for (SpeechUtterance utterance : queuedSpeech) {
                    dispatchSpeechEvent(utterance.id, "error", "Speech synthesis unavailable");
                }
                queuedSpeech.clear();
                return;
            }
            textToSpeechReady = true;
            textToSpeech.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {
                    dispatchSpeechEvent(utteranceId, "start", null);
                }

                @Override
                public void onDone(String utteranceId) {
                    dispatchSpeechEvent(utteranceId, "end", null);
                }

                @Override
                public void onError(String utteranceId) {
                    dispatchSpeechEvent(utteranceId, "error", "Speech synthesis failed");
                }
            });
            speakQueuedUtterances();
        });
    }

    private void speakQueuedUtterances() {
        if (!textToSpeechReady || textToSpeech == null) {
            return;
        }
        for (SpeechUtterance utterance : queuedSpeech) {
            Locale language = utterance.language.isEmpty()
                    ? Locale.getDefault()
                    : Locale.forLanguageTag(utterance.language);
            textToSpeech.setLanguage(language);
            textToSpeech.setSpeechRate(Math.max(0.1f, Math.min(4.0f, utterance.rate)));
            textToSpeech.setPitch(Math.max(0.1f, Math.min(2.0f, utterance.pitch)));

            Bundle params = new Bundle();
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME,
                    Math.max(0.0f, Math.min(1.0f, utterance.volume)));

            int result = textToSpeech.speak(
                    utterance.text, TextToSpeech.QUEUE_ADD, params, utterance.id);
            if (result == TextToSpeech.ERROR) {
                dispatchSpeechEvent(utterance.id, "error", "Speech synthesis failed");
            }
        }
        queuedSpeech.clear();
    }

    private void dispatchSpeechEvent(String utteranceId, String eventType, String error) {
        runOnUiThread(() -> {
            if (webView == null) {
                return;
            }
            String script = "window.__nativeSpeechEvent && window.__nativeSpeechEvent("
                    + JSONObject.quote(utteranceId) + ","
                    + JSONObject.quote(eventType) + ","
                    + JSONObject.quote(error == null ? "" : error) + ");";
            webView.evaluateJavascript(script, null);
        });
    }

    private void notifyWebViewLifecycle(String state) {
        runOnUiThread(() -> {
            if (webView == null) {
                return;
            }
            String script = "window.__onAppLifecycle && window.__onAppLifecycle("
                    + JSONObject.quote(state) + ");";
            webView.evaluateJavascript(script, null);
        });
    }

    private void installSpeechSynthesisFallback() {
        String script = "(function(){"
                + "if(typeof window.speechSynthesis!=='undefined')return;"
                + "var utterances={};var nextId=0;"
                + "window.SpeechSynthesisUtterance=function(text){"
                + "this.text=text||'';this.lang='';this.rate=1;this.pitch=1;this.volume=1;"
                + "this.onstart=null;this.onend=null;this.onerror=null;this.listeners={};};"
                + "window.SpeechSynthesisUtterance.prototype.addEventListener=function(type,fn){"
                + "(this.listeners[type]=this.listeners[type]||[]).push(fn);};"
                + "window.SpeechSynthesisUtterance.prototype.dispatchEvent=function(event){"
                + "var list=this.listeners[event.type]||[];for(var i=0;i<list.length;i++)list[i].call(this,event);"
                + "var handler=this['on'+event.type];if(typeof handler==='function')handler.call(this,event);};"
                + "window.__nativeSpeechEvent=function(id,type,error){var u=utterances[id];if(!u)return;"
                + "var e=document.createEvent('Event');e.initEvent(type,false,false);if(error)e.error=error;"
                + "u.dispatchEvent(e);if(type==='end'||type==='error'){delete utterances[id];"
                + "window.speechSynthesis.speaking=Object.keys(utterances).length>0;}};"
                + "window.speechSynthesis={speaking:false,pending:false,paused:false,"
                + "getVoices:function(){return[];},speak:function(u){if(typeof u==='string')u=new SpeechSynthesisUtterance(u);"
                + "var id=String(Date.now())+'-'+(++nextId);utterances[id]=u;this.speaking=true;"
                + "window.nativeSpeech.speak(String(u.text||''),String(u.lang||''),Number(u.rate)||1,"
                + "Number(u.pitch)||1,(u.volume==null?1:Number(u.volume)),id);},cancel:function(){utterances={};this.speaking=false;"
                + "window.nativeSpeech.stop();},pause:function(){this.paused=true;},resume:function(){this.paused=false;}};"
                + "})();";
        webView.evaluateJavascript(script, null);
    }

    private void installSpeechRecognitionFallback() {
        String script = "(function(){"
                + "if(typeof window.SpeechRecognition!=='undefined'||typeof window.webkitSpeechRecognition!=='undefined')return;"
                + "var activeRecognizer=null;"
                + "window.__nativeRecognitionResult=function(alternatives,isFinal){"
                + "if(!activeRecognizer||typeof activeRecognizer.onresult!=='function')return;"
                + "var resultList=[];"
                + "for(var i=0;i<alternatives.length;i++){resultList.push({transcript:alternatives[i],confidence:0.9});}"
                + "resultList.isFinal=Boolean(isFinal);"
                + "var event={resultIndex:0,results:[resultList]};"
                + "activeRecognizer.onresult(event);"
                + "};"
                + "window.__nativeRecognitionEvent=function(type,errorCode){"
                + "if(!activeRecognizer)return;"
                + "if(type==='start'&&typeof activeRecognizer.onstart==='function'){activeRecognizer.onstart();}"
                + "else if(type==='error'&&typeof activeRecognizer.onerror==='function'){activeRecognizer.onerror({error:errorCode||'aborted'});}"
                + "else if(type==='end'&&typeof activeRecognizer.onend==='function'){activeRecognizer.onend();}"
                + "};"
                + "var NativeRecognition=function(){"
                + "this.continuous=false;this.interimResults=false;this.lang='he-IL';this.maxAlternatives=3;"
                + "this.onstart=null;this.onresult=null;this.onerror=null;this.onend=null;"
                + "};"
                + "NativeRecognition.prototype.start=function(){"
                + "activeRecognizer=this;"
                + "window.nativeSpeechRecognition.start(String(this.lang||'he-IL'));"
                + "};"
                + "NativeRecognition.prototype.stop=function(){"
                + "window.nativeSpeechRecognition.stop();"
                + "};"
                + "NativeRecognition.prototype.abort=function(){"
                + "window.nativeSpeechRecognition.stop();"
                + "};"
                + "window.SpeechRecognition=NativeRecognition;"
                + "window.webkitSpeechRecognition=NativeRecognition;"
                + "})();";
        webView.evaluateJavascript(script, null);
    }

    private void startNativeSpeechRecognition(String languageTag) {
        if (isActivityPaused) {
            return;
        }
        activeRecognitionLanguage = (languageTag == null || languageTag.trim().isEmpty())
                ? "he-IL" : languageTag.trim();

        if (!hasAudioPermission()) {
            pendingRecognitionStartAfterPermission = true;
            requestAudioPermission();
            return;
        }

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            dispatchRecognitionError("service-not-allowed");
            dispatchRecognitionLifecycle("end");
            return;
        }

        try {
            if (nativeSpeechRecognizer == null) {
                nativeSpeechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
                nativeSpeechRecognizer.setRecognitionListener(new RecognitionListener() {
                    @Override
                    public void onReadyForSpeech(Bundle params) {
                        if (isActivityPaused) {
                            stopNativeSpeechRecognition();
                            return;
                        }
                        nativeRecognitionActive = true;
                        dispatchRecognitionLifecycle("start");
                    }

                    @Override
                    public void onBeginningOfSpeech() {}

                    @Override
                    public void onRmsChanged(float rmsdB) {}

                    @Override
                    public void onBufferReceived(byte[] buffer) {}

                    @Override
                    public void onEndOfSpeech() {}

                    @Override
                    public void onError(int error) {
                        nativeRecognitionActive = false;
                        if (isActivityPaused) {
                            return;
                        }
                        dispatchRecognitionError(mapAndroidSpeechError(error));
                        dispatchRecognitionLifecycle("end");
                    }

                    @Override
                    public void onResults(Bundle results) {
                        nativeRecognitionActive = false;
                        if (isActivityPaused) {
                            return;
                        }
                        ArrayList<String> matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        dispatchRecognitionMatches(matches, true);
                        dispatchRecognitionLifecycle("end");
                    }

                    @Override
                    public void onPartialResults(Bundle partialResults) {
                        if (isActivityPaused) {
                            return;
                        }
                        ArrayList<String> matches = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        dispatchRecognitionMatches(matches, false);
                    }

                    @Override
                    public void onEvent(int eventType, Bundle params) {}
                });
            }

            if (nativeRecognitionActive) {
                nativeSpeechRecognizer.cancel();
            }

            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, activeRecognitionLanguage);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, activeRecognitionLanguage);
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
            nativeSpeechRecognizer.startListening(intent);
        } catch (SecurityException ex) {
            nativeRecognitionActive = false;
            if (!isActivityPaused) {
                dispatchRecognitionError("not-allowed");
                dispatchRecognitionLifecycle("end");
            }
        } catch (Exception ex) {
            nativeRecognitionActive = false;
            if (!isActivityPaused) {
                dispatchRecognitionError("aborted");
                dispatchRecognitionLifecycle("end");
            }
        }
    }

    private void stopNativeSpeechRecognition() {
        nativeRecognitionActive = false;
        if (nativeSpeechRecognizer != null) {
            try {
                nativeSpeechRecognizer.cancel();
            } catch (Exception ignored) {
            }
        }
    }

    private String mapAndroidSpeechError(int errorCode) {
        switch (errorCode) {
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return "no-speech";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                return "network";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "not-allowed";
            case SpeechRecognizer.ERROR_AUDIO:
                return "audio-capture";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                return "busy";
            default:
                return "aborted";
        }
    }

    private void dispatchRecognitionMatches(ArrayList<String> matches, boolean isFinal) {
        if (matches == null || matches.isEmpty()) {
            return;
        }
        runOnUiThread(() -> {
            if (webView == null) {
                return;
            }
            JSONArray jsonArray = new JSONArray(matches);
            String script = "window.__nativeRecognitionResult && window.__nativeRecognitionResult("
                    + jsonArray.toString() + "," + isFinal + ");";
            webView.evaluateJavascript(script, null);
        });
    }

    private void dispatchRecognitionError(String errorCode) {
        runOnUiThread(() -> {
            if (webView == null) {
                return;
            }
            String script = "window.__nativeRecognitionEvent && window.__nativeRecognitionEvent('error',"
                    + JSONObject.quote(errorCode) + ");";
            webView.evaluateJavascript(script, null);
        });
    }

    private void dispatchRecognitionLifecycle(String eventType) {
        runOnUiThread(() -> {
            if (webView == null) {
                return;
            }
            String script = "window.__nativeRecognitionEvent && window.__nativeRecognitionEvent("
                    + JSONObject.quote(eventType) + ",'');";
            webView.evaluateJavascript(script, null);
        });
    }

    private final View.OnClickListener onPrimaryNavClick = v -> {
        String label = currentNextPageLabel;
        String targetUrl = lungPageUrl;
        if (label.equals(lungLabel) || label.isEmpty()) {
            targetUrl = lungPageUrl;
        }
        if (label.equals(secretariatLabel) || label.isEmpty()) {
            targetUrl = secretariatUrl;
        }
        if (targetUrl.isEmpty()) {
            targetUrl = lungPageUrl;
            showAlertDialog(getApplicationContext(), "לידיעתך", "יופל דף הרשי", "Ok", null, null, null, null, 1, 0, 0, 0, null);
        }
        if (targetUrl.equals(originalSecretariatUrl)) {
            pendingAutoLoginToSecretariat = true;
            isInSecretariatPage = false;
        } else {
            pendingAutoLoginToSecretariat = false;
        }
        webView.loadUrl(targetUrl);
    };

    private final View.OnClickListener onSecondaryNavClick = v -> {
        String label = currentNextPageLabel;
        String targetUrl = lungPageUrl;
        if (label.equals(lungLabel) || label.isEmpty()) {
            targetUrl = secretariatUrl;
        }
        if (label.equals(secretariatLabel) || label.isEmpty()) {
            targetUrl = lungPageUrl;
        }
        if (targetUrl.equals(originalSecretariatUrl)) {
            pendingAutoLoginToSecretariat = true;
            isInSecretariatPage = false;
            hasSubmittedAutoLogin = false;
        } else {
            pendingAutoLoginToSecretariat = false;
        }
        webView.loadUrl(targetUrl);
    };

    @Override
    public void onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack();
            return;
        }
        if (backPressCount == 0) {
            Toast.makeText(getApplicationContext(), " כדי לצאת ללחוץ פעם נוספת", Toast.LENGTH_LONG).show();
        }
        if (backPressCount == 1) {
            confirmExitDialog();
        }
        backPressCount = 1;
        mainHandler.postDelayed(() -> backPressCount = 0, 3000);
    }

    @Override
    public void onPause() {
        isActivityPaused = true;
        super.onPause();
        isPaused = true;
        notifyWebViewLifecycle("pause");
        stopNativeSpeechRecognition();
    }

    @Override
    public void onResume() {
        super.onResume();
        isActivityPaused = false;
        mainHandler.postDelayed(() -> {
            if (!isActivityPaused) {
                notifyWebViewLifecycle("resume");
            }
        }, 250);
    }

    @Override
    protected void onDestroy() {
        isActivityPaused = true;
        if (textToSpeech != null) {
            textToSpeech.stop();
            textToSpeech.shutdown();
            textToSpeech = null;
        }
        if (nativeSpeechRecognizer != null) {
            nativeSpeechRecognizer.destroy();
            nativeSpeechRecognizer = null;
        }
        super.onDestroy();
        isPaused = true;
        webView.clearHistory();
        Toast.makeText(this, "להתראות.", Toast.LENGTH_LONG).show();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 0, 0, " יציאה ");
        menu.add(0, 1, 1, " בטל ");
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case 0:
                confirmExitDialog();
                return true;
            case 1:
                return true;
            default:
                return false;
        }
    }

    public void confirmExitDialog() {
        layoutInflater = getLayoutInflater();
        exitDialogTitleView = layoutInflater.inflate(R.layout.my_dialog, null);
        showAlertDialog(
                MainActivity.this,
                "יציאה!",
                "בטוח רוצה לצאת?",
                "כן",
                "לא",
                null,
                (dialog, which) -> {
                    Toast.makeText(getApplicationContext(), "שלום!", Toast.LENGTH_LONG).show();
                    finish();
                },
                (dialog, which) -> {},
                1, 1, 0, 1, exitDialogTitleView
        );
    }

    public static void showAlertDialog(
            Context context,
            String title,
            String message,
            String positiveBtnText,
            String negativeBtnText,
            String neutralBtnText,
            DialogInterface.OnClickListener positiveListener,
            DialogInterface.OnClickListener negativeListener,
            int showPositive,
            int showNegative,
            int showNeutral,
            int useCustomTitle,
            View customTitleView
    ) {
        AlertDialog dialog = new AlertDialog.Builder(context).create();
        if (useCustomTitle == 1) {
            dialog.setCustomTitle(customTitleView);
        } else {
            dialog.setTitle(title);
            dialog.setMessage(message);
        }
        dialog.setCancelable(false);
        if (showPositive == 1) {
            dialog.setButton(DialogInterface.BUTTON_POSITIVE, positiveBtnText, positiveListener);
        }
        if (showNegative == 1) {
            dialog.setButton(DialogInterface.BUTTON_NEGATIVE, negativeBtnText, negativeListener);
        }
        if (showNeutral == 1) {
            dialog.setButton(DialogInterface.BUTTON_NEUTRAL, neutralBtnText, positiveListener);
        }
        dialog.show();
    }

    public void scheduleLabelSync(int delayMs) {
        mainHandler.postDelayed(() -> {
            if (shouldShowMainButtonLabel || shouldReturnToMain) {
                shouldShowMainButtonLabel = false;
                shouldReturnToMain = false;
                if (!isInSecretariatPage) {
                    primaryNavButton.setText(secretariatLabel);
                    secondaryNavButton.setText(lungLabel);
                }
            }
            if (!isPaused) {
                isLabelSyncStopped = false;
                scheduleLabelSync(6000);
            } else {
                isLabelSyncStopped = true;
            }
        }, delayMs);
    }

    public void openApkDownloadInBrowser() {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(apkDownloadUrl));
        startActivity(intent);
    }

    public class JavascriptBridge {
        @JavascriptInterface
        public void baja_apli() {
            openApkDownloadInBrowser();
        }

        @JavascriptInterface
        public void pasa(String action, String username, String password) {
            if ("pase".equals(action)) {
                shouldReturnToMain = false;
                shouldShowMainButtonLabel = true;
                savedUsername = username;
                savedPassword = password;
                hasSubmittedAutoLogin = false;
                isInSecretariatPage = false;
                secretariatUrl = lungPageUrl;
                secretariatLabel = lungLabel;
            }
            if ("regresa".equals(action)) {
                shouldReturnToMain = true;
                shouldShowMainButtonLabel = false;
                savedUsername = username;
                savedPassword = password;
                hasSubmittedAutoLogin = false;
                isInSecretariatPage = false;
                secretariatUrl = originalSecretariatUrl;
                secretariatLabel = originalSecretariatLabel;
            }
            currentNextPageLabel = secretariatLabel;
            if ("baca".equals(action)) {
                shouldShowMainButtonLabel = false;
                currentNextPageLabel = lungLabel;
                isInSecretariatPage = true;
            }
            if (isLabelSyncStopped) {
                scheduleLabelSync(1000);
            }
        }
    }

    private class NativeSpeechHandler {
        @JavascriptInterface
        public void speak(String text, String language, float rate, float pitch, float volume, String id) {
            runOnUiThread(() -> {
                if (textToSpeechInitializationFailed) {
                    dispatchSpeechEvent(id, "error", "Speech synthesis unavailable");
                    return;
                }
                queuedSpeech.add(new SpeechUtterance(text, language, rate, pitch, volume, id));
                speakQueuedUtterances();
            });
        }

        @JavascriptInterface
        public void stop() {
            runOnUiThread(() -> {
                queuedSpeech.clear();
                if (textToSpeech != null) {
                    textToSpeech.stop();
                }
            });
        }
    }

    private class NativeSpeechRecognitionHandler {
        @JavascriptInterface
        public void start(String language) {
            runOnUiThread(() -> startNativeSpeechRecognition(language));
        }

        @JavascriptInterface
        public void stop() {
            runOnUiThread(MainActivity.this::stopNativeSpeechRecognition);
        }
    }

    private static class SpeechUtterance {
        final String text;
        final String language;
        final float rate;
        final float pitch;
        final float volume;
        final String id;

        SpeechUtterance(String text, String language, float rate, float pitch, float volume, String id) {
            this.text = text;
            this.language = language;
            this.rate = rate;
            this.pitch = pitch;
            this.volume = volume;
            this.id = id;
        }
    }
}