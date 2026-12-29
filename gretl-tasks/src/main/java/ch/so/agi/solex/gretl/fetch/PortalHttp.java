package ch.so.agi.solex.gretl.fetch;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

@FunctionalInterface
interface PortalHttp {
    record Response(int status, byte[] body, String etag) {}

    Response get(String url, String etag) throws IOException, InterruptedException;

    static PortalHttp online(HttpClient client, Runnable check, long pauseMillis) {
        return (url, etag) -> {
            var builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60))
                    .header("User-Agent", "SO-LEX/1.0");
            if (etag != null) builder.header("If-None-Match", etag);
            var request = builder.build();
            for (int attempt = 0; ; attempt++) {
                check.run();
                Thread.sleep(pauseMillis << attempt);
                HttpResponse<byte[]> response;
                try {
                    response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
                } catch (IOException ex) {
                    if (attempt < 2) continue;
                    throw new IOException("Download failed: " + url, ex);
                }
                int status = response.statusCode();
                if (status == 200 || (status == 304 && etag != null)) {
                    long expected = response.headers().firstValueAsLong("Content-Length").orElse(-1);
                    if (status == 200 && expected >= 0 && response.body().length != expected)
                        throw new IOException("Incomplete response: " + url);
                    return new Response(status, response.body(), response.headers().firstValue("ETag").orElse(null));
                }
                if (status < 500 || attempt == 2) throw new IOException("HTTP " + status + ": " + url);
            }
        };
    }
}
