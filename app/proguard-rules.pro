# Remove sherpa-onnx 350 MB voice model from the app.
# No local voice model is bundled — Android's system SpeechRecognizer is used.
implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")
implementation("androidx.room:room-runtime:2.7.1")
implementation("androidx.room:room-ktx:2.7.1")
ksp("androidx.room:room-compiler:2.7.1")
