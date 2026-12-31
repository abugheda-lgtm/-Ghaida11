package com.ghaida.photosort;

final class Photo {
    static final int PEOPLE = 0, DOCS = 1, VIEWS = 2, OTHER = 3;
    static final String[] NAMES = {"صور شخصية", "وثائق", "مناظر", "أخرى"};
    long id, size, modified;
    String path;
    volatile int cat = -1;

    String key() { return id + ":" + size + ":" + modified; }
    android.net.Uri uri() {
        return android.content.ContentUris.withAppendedId(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
    }
}
