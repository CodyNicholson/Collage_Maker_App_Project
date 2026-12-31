# Privacy Policy — Collage Maker

**Last Updated:** December 29, 2026  
**Developer:** Cody Liam Nicholson  
**Location:** Chicago, IL, USA

## 1. Summary

Collage Maker is a 100% offline, ad-free Android application. We do **not** collect, store on external servers, transmit, sell, or share any personal data, photos, usage analytics, or crash reports.

## 2. Permissions

Collage Maker declares **zero** runtime or network permissions:
- **No Internet access:** The app cannot send or receive data over the network.
- **No broad storage/media permissions:** Photos are imported strictly through the system Android Photo Picker (`PickMultipleVisualMedia` / `PickVisualMedia`), which only grants temporary access to the specific images you select.
- **Scoped exports:** Finished collages are saved directly to your device's `Pictures/CollageMaker` folder via Android `MediaStore`.

## 3. On-Device Data Storage

To let you edit drafts later even after temporary Photo Picker grants expire, Collage Maker stores:
- Copies of photos used in your active drafts inside the app's private internal storage (`filesDir/draft_media/`), deduplicated by content hash.
- Draft layout metadata and small thumbnails inside an on-device Room database and private storage (`filesDir/draft_thumbnails/`).

Deleting a draft removes its metadata, thumbnail, and any unreferenced media files from the app's private storage. Uninstalling the app removes all app-private data immediately.

## 4. Third-Party Services & Advertising

Collage Maker contains:
- **Zero advertisements**
- **Zero analytics or tracking SDKs**
- **Zero crash-reporting SDKs**
- **Zero watermarks**

## 5. Children's Privacy

Because Collage Maker collects no data from any user, it does not knowingly collect personal information from children.

## 6. Contact

For questions regarding this Privacy Policy, contact:

**Cody Liam Nicholson**  
Chicago, IL, USA
