# Document upload, camera capture, and scanner requirements

This document records the requested document-management behavior for the Android app. It is a specification, not a claim that the feature is already implemented.

## Availability
Provide the same document actions anywhere a record accepts attachments in the People, Foreign Nationals, and Watch sections. Keep each section's attachments isolated with its own records.

## Add documents
- Pick existing files from Android's system document picker, including images, videos, PDFs, and other supported file types.
- Capture a still photo directly from the app and attach it to the current record.
- Record a video directly from the app and attach it to the current record.
- Show attachment name/type, preview where supported, date added, open/share, and remove actions.
- Preserve original files; image enhancement must create a separate processed copy unless the user explicitly chooses to replace the original.
- Use Android's Storage Access Framework / content URIs and scoped storage; do not require broad storage access.

## Document scanner
- Offer a dedicated Scan document action beside ordinary camera capture.
- Detect page/document boundaries automatically, with manual corner adjustment when detection is inaccurate.
- Correct perspective and rotate/deskew the page.
- Apply readable document filters: original color, enhanced color, grayscale, and black-and-white/text.
- Improve legibility through controlled contrast, brightness, shadow reduction, and sharpening without presenting enhancement as recovery of details that were never captured.
- Preview original and processed results; allow retake, reorder, crop, rotate, delete, and confirm before attaching.
- Support multi-page scanning and export the pages as one PDF, while optionally retaining individual page images.
- Keep the original capture available so users can verify that processing did not alter important content.

## Offline and privacy requirements
- All capture, image processing, PDF creation, and attachment handling must work fully offline.
- Do not upload documents or media to a server or third-party service.
- Store attachments locally and include them in encrypted backup/restore and transfer between Android and Windows versions.
- Handle large video files and multi-page PDFs without loading entire files into memory; use streaming/file-based processing and show progress for long operations.
- Request camera permission only when the user invokes camera capture or scanning; explain the purpose and handle denial gracefully.

## Acceptance checks
- File picker, photo capture, and video capture each attach successfully to the correct record in all three sections.
- Scanner detects a typical flat page, supports manual correction, and exports a readable multi-page PDF.
- Original and processed versions can be distinguished and the original remains available.
- No network connection is needed for any of these operations.
- Attachments remain associated with their records after app restart and encrypted backup/restore.
