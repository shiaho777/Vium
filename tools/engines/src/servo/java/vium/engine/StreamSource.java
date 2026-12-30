package vium.engine;

import android.net.Uri;
import android.os.SystemClock;

import androidx.media3.common.C;
import androidx.media3.datasource.BaseDataSource;
import androidx.media3.datasource.DataSpec;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Collections;
import java.util.List;
import java.util.Map;

final class StreamSource extends BaseDataSource {
    private final int id;
    private final long size;
    private final URI origin;
    private final boolean license;
    private HttpURLConnection connection;
    private InputStream input;
    private long position, remaining;
    private Uri uri;

    StreamSource(int id, long size) {
        super(true);
        this.id = id;
        this.size = size;
        origin = null;
        license = false;
    }

    StreamSource(URI origin, boolean license) {
        super(true);
        id = 0;
        size = C.LENGTH_UNSET;
        this.origin = origin;
        this.license = license;
    }

    static boolean same(URI first, URI next) {
        return first.getHost() != null && first.getHost().equalsIgnoreCase(next.getHost())
                && first.getScheme().equalsIgnoreCase(next.getScheme()) && port(first) == port(next)
                && next.getRawUserInfo() == null;
    }

    private static int port(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private boolean allowsSegment(URI target, DataSpec spec) {
        if (license || spec.httpMethod != DataSpec.HTTP_METHOD_GET || spec.httpBody != null) return false;
        if (!"https".equals(origin.getScheme()) || !"https".equals(target.getScheme())
                || port(origin) != 443 || port(target) != 443 || target.getRawUserInfo() != null
                || !"cdndirector.dailymotion.com".equalsIgnoreCase(origin.getHost())) return false;
        String host = target.getHost();
        return host != null && host.toLowerCase(java.util.Locale.ROOT).endsWith(".dmcdn.net");
    }

    @Override public long open(DataSpec spec) throws IOException {
        transferInitializing(spec);
        position = spec.position;
        remaining = spec.length;
        if (origin == null) {
            if (size >= 0) {
                if (position > size) throw new IOException("Offset outside media");
                remaining = remaining < 0 ? size-position : Math.min(remaining,size-position);
            }
        } else {
            openHttp(spec);
        }
        uri = spec.uri;
        transferStarted(spec);
        return remaining;
    }

    private void openHttp(DataSpec spec) throws IOException {
        URI target;
        try { target = URI.create(spec.uri.toString()); }
        catch (IllegalArgumentException badUrl) { throw new IOException(badUrl); }
        if (!(same(origin,target) || allowsSegment(target,spec)) || !("https".equals(target.getScheme())
                || (!license && "http".equals(target.getScheme())))) throw new IOException("Media origin refused");
        if (license != (spec.httpMethod == DataSpec.HTTP_METHOD_POST)) throw new IOException("Media method refused");
        connection = (HttpURLConnection)target.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(20000);
        connection.setUseCaches(false);
        connection.setRequestProperty("Accept-Encoding","identity");
        if (license) {
            connection.setDoOutput(true);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type",spec.httpRequestHeaders.getOrDefault("Content-Type","application/json"));
            if (spec.httpBody == null || spec.httpBody.length > 262144) throw new IOException("Invalid license request");
            try (var output = connection.getOutputStream()) { output.write(spec.httpBody); }
        } else if (position != 0 || remaining >= 0) {
            connection.setRequestProperty("Range","bytes="+position+"-"+(remaining<0 ? "" : position+remaining-1));
        }
        int code = connection.getResponseCode();
        if (code != 200 && code != 206) throw new IOException("Media HTTP "+code);
        input = connection.getInputStream();
        long length = connection.getContentLengthLong();
        if (code == 200 && position > 0) {
            long skip = position;
            while (skip > 0) {
                long n = input.skip(skip);
                if (n == 0) {
                    if (input.read() < 0) throw new IOException("Missing range");
                    n = 1;
                }
                skip -= n;
            }
            if (length >= 0) length -= position;
        }
        if (remaining < 0) remaining = length;
        if (license && remaining > 1048576) throw new IOException("Invalid license size");
    }

    @Override public int read(byte[] bytes,int start,int count) throws IOException {
        if (count == 0) return 0;
        if (remaining == 0) return C.RESULT_END_OF_INPUT;
        if (remaining >= 0) count = (int)Math.min(count,remaining);
        int n;
        if (input != null) {
            n = input.read(bytes,start,count);
            if (license && position+n > 1048576) throw new IOException("Invalid license size");
        } else {
            long deadline = SystemClock.elapsedRealtime()+30000;
            for (;;) {
                if (Thread.interrupted()) throw new InterruptedIOException();
                n = ServoNative.readMedia(id,position,bytes,start,count);
                if (n < -1) throw new IOException("Media document closed");
                if (n != 0) break;
                if (SystemClock.elapsedRealtime() >= deadline) throw new IOException("Media read timed out");
                try { Thread.sleep(12); } catch (InterruptedException e) { throw new InterruptedIOException(); }
            }
        }
        if (n < 0) return C.RESULT_END_OF_INPUT;
        position += n;
        if (remaining >= 0) remaining -= n;
        bytesTransferred(n);
        return n;
    }

    @Override public Uri getUri() { return uri; }

    @Override public Map<String,List<String>> getResponseHeaders() {
        return connection == null ? Collections.emptyMap() : connection.getHeaderFields();
    }

    @Override public void close() throws IOException {
        try {
            if (input != null) input.close();
        } finally {
            input = null;
            if (connection != null) connection.disconnect();
            connection = null;
            if (uri != null) {
                uri = null;
                transferEnded();
            }
        }
    }
}
