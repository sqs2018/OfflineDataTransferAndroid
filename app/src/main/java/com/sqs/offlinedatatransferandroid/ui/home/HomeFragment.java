package com.sqs.offlinedatatransferandroid.ui.home;
import android.Manifest;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;
import android.util.Size;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.Toast;
import android.widget.VideoView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.FileOutputOptions;
import androidx.camera.video.MediaStoreOutputOptions;
import androidx.camera.video.Quality;
import androidx.camera.video.QualitySelector;
import androidx.camera.video.Recorder;
import androidx.camera.video.Recording;
import androidx.camera.video.VideoCapture;
import androidx.camera.video.VideoRecordEvent;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;
import com.sqs.offlinedatatransferandroid.R;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class HomeFragment extends Fragment {
    private static final String TAG = "HomeFragment";
    private static final int REQUEST_CODE_PERMISSIONS = 10;
    private static final String[] REQUIRED_PERMISSIONS = {
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
    };

    private ExecutorService cameraExecutor;
    private VideoCapture<Recorder> videoCapture;
    private Recording recording;
    private Uri savedVideoUri;
    private PreviewView previewView;
    private Button recordButton;
    private Button processButton;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_home, container, false);

        previewView = view.findViewById(R.id.previewView);
        recordButton = view.findViewById(R.id.recordButton);
        processButton = view.findViewById(R.id.processButton);

        cameraExecutor = Executors.newSingleThreadExecutor();

        recordButton.setOnClickListener(v -> {
            if (recording != null) {
                stopRecording();
                recordButton.setText("Start Recording");
                processButton.setVisibility(View.VISIBLE);
            } else {
                startRecording();
                recordButton.setText("Stop Recording");
                processButton.setVisibility(View.GONE);
            }
        });

        processButton.setOnClickListener(v -> {
            if (savedVideoUri != null) {
                processVideoForQRCodes(savedVideoUri);
            } else {
                Toast.makeText(getContext(), "No video recorded yet", Toast.LENGTH_SHORT).show();
            }
        });

        if (allPermissionsGranted()) {
            startCamera();
        } else {
            requestPermissions(REQUIRED_PERMISSIONS, REQUEST_CODE_PERMISSIONS);
        }

        return view;
    }

    private boolean allPermissionsGranted() {
        for (String permission : REQUIRED_PERMISSIONS) {
            if (ContextCompat.checkSelfPermission(requireContext(), permission) != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        if (requestCode == REQUEST_CODE_PERMISSIONS) {
            if (allPermissionsGranted()) {
                startCamera();
            } else {
                Toast.makeText(getContext(), "Permissions not granted by the user.", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void startCamera() {
        CameraSelector cameraSelector = new CameraSelector.Builder()
                .requireLensFacing(CameraSelector.LENS_FACING_BACK)
                .build();

        Preview preview = new Preview.Builder().build();
        preview.setSurfaceProvider(previewView.getSurfaceProvider());

        Recorder recorder = new Recorder.Builder()
                .setQualitySelector(QualitySelector.from(Quality.HIGHEST))
                .build();
        videoCapture = VideoCapture.withOutput(recorder);

        try {
            androidx.camera.lifecycle.ProcessCameraProvider cameraProvider =
                    ProcessCameraProvider.getInstance(requireContext()).get();

            cameraProvider.unbindAll();
            cameraProvider.bindToLifecycle(
                    this,
                    cameraSelector,
                    preview,
                    videoCapture);
        } catch (Exception e) {
            Log.e(TAG, "Use case binding failed", e);
        }
    }

    private void startRecording() {
        if (videoCapture == null) {
            return;
        }

        String name = new SimpleDateFormat("yyyy-MM-dd-HH-mm-ss-SSS", Locale.US)
                .format(new Date());

        ContentValues contentValues = new ContentValues();
        contentValues.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        contentValues.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.P) {
            contentValues.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/CameraX-Video");
        }

        MediaStoreOutputOptions outputOptions = new MediaStoreOutputOptions.Builder(
                requireContext().getContentResolver(),
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
                .setContentValues(contentValues)
                .build();

        recording = videoCapture.getOutput()
                .prepareRecording(requireContext(), outputOptions)
                .start(ContextCompat.getMainExecutor(requireContext()), event -> {
                    if (event instanceof VideoRecordEvent.Start) {
                        // Recording started
                    } else if (event instanceof VideoRecordEvent.Finalize) {
                        VideoRecordEvent.Finalize finalizeEvent = (VideoRecordEvent.Finalize) event;
                        if (finalizeEvent.hasError()) {
                            recording.close();
                            recording = null;
                            Toast.makeText(getContext(), "Recording failed", Toast.LENGTH_SHORT).show();
                        } else {
                            savedVideoUri = finalizeEvent.getOutputResults().getOutputUri();
                            Toast.makeText(getContext(), "Video saved", Toast.LENGTH_SHORT).show();
                        }
                    }
                });
    }

    private void stopRecording() {
        if (recording != null) {
            recording.stop();
            recording = null;
        }
    }

    private void processVideoForQRCodes(Uri videoUri) {
        new Thread(() -> {
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            MediaExtractor extractor = new MediaExtractor();
            List<String> detectedQRCodes = new ArrayList<>();
            int frameCount = 0;
            int framesProcessed = 0;
            long interval = 0;

            try {
                // Initialize retriever with video URI
                retriever.setDataSource(requireContext(), videoUri);

                // Get video duration and frame rate
                String durationStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                long durationMs = Long.parseLong(durationStr);

                String frameRateStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE);
                float frameRate = frameRateStr != null ? Float.parseFloat(frameRateStr) : 30; // default to 30fps

                // Calculate total frames and processing interval
                frameCount = (int) (durationMs * frameRate / 1000);
                interval = (long) (1000 / frameRate); // time between frames in ms

                // Initialize extractor
                extractor.setDataSource(requireContext(), videoUri, null);

                // Find the video track
                int videoTrackIndex = -1;
                for (int i = 0; i < extractor.getTrackCount(); i++) {
                    MediaFormat format = extractor.getTrackFormat(i);
                    String mime = format.getString(MediaFormat.KEY_MIME);
                    if (mime.startsWith("video/")) {
                        videoTrackIndex = i;
                        break;
                    }
                }

                if (videoTrackIndex == -1) {
                    throw new RuntimeException("No video track found");
                }

                extractor.selectTrack(videoTrackIndex);

                // Process frames at regular intervals
                for (long timeUs = 0; timeUs < durationMs * 1000; timeUs += interval * 1000) {
                    // Get frame at current time
                    Bitmap frame = retriever.getFrameAtTime(timeUs,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC);

                    if (frame != null) {
                        // Process frame for QR codes
                        String qrContent = detectQRCodeInFrame(frame);
                        if (qrContent != null) {
                            detectedQRCodes.add(String.format(Locale.US,
                                    "Frame %d (%.2fs): %s",
                                    framesProcessed, timeUs / 1000000.0, qrContent));
                        }

                        framesProcessed++;

                        // Update progress occasionally
                        if (framesProcessed % 10 == 0) {
                            final int progress = (int) ((timeUs * 100) / (durationMs * 1000));
                            requireActivity().runOnUiThread(() ->
                                    Toast.makeText(getContext(),
                                            "Processing: " + progress + "%",
                                            Toast.LENGTH_SHORT).show());
                        }
                    }
                }

                // Show final results
                int finalFramesProcessed = framesProcessed;
                requireActivity().runOnUiThread(() -> showResults(detectedQRCodes, finalFramesProcessed));

            } catch (Exception e) {
                Log.e(TAG, "Error processing video", e);
                requireActivity().runOnUiThread(() ->
                        Toast.makeText(getContext(),
                                "Error processing video: " + e.getMessage(),
                                Toast.LENGTH_LONG).show());
            } finally {
                try {
                    retriever.release();
                    extractor.release();
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }

            }
        }).start();
    }

    private String detectQRCodeInFrame(Bitmap frame) {
        try {
            int[] pixels = new int[frame.getWidth() * frame.getHeight()];
            frame.getPixels(pixels, 0, frame.getWidth(), 0, 0, frame.getWidth(), frame.getHeight());

            // Convert to grayscale
            byte[] luminance = new byte[pixels.length];
            for (int i = 0; i < pixels.length; i++) {
                int r = (pixels[i] >> 16) & 0xff;
                int g = (pixels[i] >> 8) & 0xff;
                int b = pixels[i] & 0xff;
                luminance[i] = (byte) ((r + g + b) / 3);
            }

            PlanarYUVLuminanceSource source = new PlanarYUVLuminanceSource(
                    luminance, frame.getWidth(), frame.getHeight(),
                    0, 0, frame.getWidth(), frame.getHeight(), false);

            BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));
            Result result = new MultiFormatReader().decode(bitmap);
            return result.getText();
        } catch (Exception e) {
            return null; // No QR code found
        }
    }

    private void showResults(List<String> detectedQRCodes, int totalFrames) {
        if (detectedQRCodes.isEmpty()) {
            Toast.makeText(getContext(),
                    "No QR codes detected in " + totalFrames + " frames",
                    Toast.LENGTH_LONG).show();
        } else {
            StringBuilder result = new StringBuilder();
            result.append("Detected ").append(detectedQRCodes.size())
                    .append(" QR codes in ").append(totalFrames).append(" frames:\n\n");

            for (String code : detectedQRCodes) {
                result.append(code).append("\n\n");
            }

            // Show in a dialog or larger view for better readability
            new AlertDialog.Builder(requireContext())
                    .setTitle("QR Code Detection Results")
                    .setMessage(result.toString())
                    .setPositiveButton("OK", null)
                    .show();
        }
    }



    @Override
    public void onDestroy() {
        super.onDestroy();
        if (cameraExecutor != null) {
            cameraExecutor.shutdown();
        }
    }
}