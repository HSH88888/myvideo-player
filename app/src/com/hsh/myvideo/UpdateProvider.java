package com.hsh.myvideo;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * 내려받은 업데이트 `.apk` 하나를 설치기에 읽기 전용으로 내주는 최소 ContentProvider.
 *
 * AndroidX(FileProvider)를 쓰지 않는 앱이라 직접 만들었다. 하는 일은 셋뿐이다.
 *   · {@link #openFile}  content://com.hsh.myvideo.files/p/&lt;경로&gt; → 실제 파일(읽기 전용)
 *   · {@link #getType}   `application/vnd.android.package-archive`
 *   · {@link #query}     이름·크기(OpenableColumns)
 *
 * **앱의 캐시 폴더 밖은 절대 내주지 않는다** (`Files.underAppCache`) — 업데이트로 받은 파일 하나만
 * 넘기기 위한 통로이고, 다른 파일은 이 앱도 다른 앱에 넘길 이유가 없다. 쓰기는 모두 막는다.
 *
 * AndroidManifest: exported="false" + grantUriPermissions="true" — 우리가
 * FLAG_GRANT_READ_URI_PERMISSION 으로 알려 준 설치기만 그 URI 하나를 읽을 수 있다.
 */
public class UpdateProvider extends ContentProvider {

    @Override
    public boolean onCreate() {
        return true;
    }

    private File fileFor(Uri uri) throws FileNotFoundException {
        if (uri == null) throw new FileNotFoundException("uri 없음");
        String path = Files.pathOf(uri.getEncodedPath());
        if (path == null) throw new FileNotFoundException("MyVideo URI 가 아닙니다: " + uri);
        if (getContext() == null || !Files.underAppCache(getContext(), path)) {
            throw new FileNotFoundException("넘길 수 없는 위치: " + path);
        }
        File f = new File(path);
        if (!f.exists()) throw new FileNotFoundException("파일이 없습니다: " + path);
        if (f.isDirectory()) throw new FileNotFoundException("폴더는 넘기지 않습니다: " + path);
        return f;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = fileFor(uri);
        // 넘겨받은 설치기가 'w' 로 열어도 읽기 전용으로만 — 받은 파일을 고쳐 쓰지 못하게.
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return Files.MIME_APK;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,
                        String sortOrder) {
        File f;
        try {
            f = fileFor(uri);
        } catch (FileNotFoundException e) {
            return null;
        }
        String[] cols = projection != null ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor c = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = f.getName();
            else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
            else row[i] = null;
        }
        c.addRow(row);
        return c;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("MyVideo 는 읽기 전용입니다");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("MyVideo 는 읽기 전용입니다");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("MyVideo 는 읽기 전용입니다");
    }
}
