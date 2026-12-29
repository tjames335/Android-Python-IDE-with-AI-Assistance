package com.pypocket.api;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.appcheck.FirebaseAppCheck;
import org.springframework.stereotype.Component;

@Component
public class FirebaseCallerVerifier implements CallerVerifier {
    private final FirebaseApp app;
    private final ApiSettings settings;

    public FirebaseCallerVerifier(ApiSettings settings) throws Exception {
        this.settings = settings;
        app = FirebaseApp.initializeApp(FirebaseOptions.builder()
            .setCredentials(GoogleCredentials.getApplicationDefault())
            .setProjectId(settings.firebaseProjectId()).build(), "pypocket-api");
    }

    @Override public String verify(String idToken, String appCheckToken) throws Exception {
        var checked = FirebaseAppCheck.getInstance(app).verifyToken(appCheckToken);
        if (!settings.firebaseAppId().equals(checked.getAppId())) {
            throw new SecurityException("App is not allowed");
        }
        return FirebaseAuth.getInstance(app).verifyIdToken(idToken).getUid();
    }

    @jakarta.annotation.PreDestroy
    public void close() { app.delete(); }
}
