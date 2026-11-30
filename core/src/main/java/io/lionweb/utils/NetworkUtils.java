package io.lionweb.utils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import javax.annotation.Nonnull;

/**
 * Utility class for network-related operations, including retrieving and processing content from
 * URLs. This class is not intended to be instantiated.
 */
public class NetworkUtils {

  /** Number of attempts performed before giving up on a transient network failure. */
  private static final int MAX_ATTEMPTS = 3;

  /** Base delay, in milliseconds, used for the exponential backoff between retries. */
  private static final long RETRY_BASE_DELAY_MS = 500;

  /** Timeout, in milliseconds, for establishing the connection. */
  private static final int CONNECT_TIMEOUT_MS = 15_000;

  /** Timeout, in milliseconds, for reading from the connection once it is established. */
  private static final int READ_TIMEOUT_MS = 15_000;

  private NetworkUtils() {
    // Prevent instantiation
  }

  public static @Nonnull String getStringFromUrl(@Nonnull URL url, @Nonnull Charset charset)
      throws IOException {
    Objects.requireNonNull(url, "url cannot be null");
    Objects.requireNonNull(charset, "charset cannot be null");
    return inputStreamToString(urlToInputStream(url, null), charset);
  }

  public static @Nonnull String getStringFromUrl(@Nonnull URL url) throws IOException {
    Objects.requireNonNull(url, "url cannot be null");
    return getStringFromUrl(url, StandardCharsets.UTF_8);
  }

  private static String inputStreamToString(InputStream inputStream, Charset charset)
      throws IOException {
    try (ByteArrayOutputStream result = new ByteArrayOutputStream()) {
      byte[] buffer = new byte[1024];
      int length;
      while ((length = inputStream.read(buffer)) != -1) {
        result.write(buffer, 0, length);
      }

      return result.toString(charset.name());
    }
  }

  private static InputStream urlToInputStream(URL url, Map<String, String> args)
      throws IOException {
    IOException lastException = null;
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      try {
        return attemptUrlToInputStream(url, args);
      } catch (IOException e) {
        lastException = e;
        if (attempt < MAX_ATTEMPTS) {
          try {
            Thread.sleep(RETRY_BASE_DELAY_MS * (1L << (attempt - 1)));
          } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw e;
          }
        }
      }
    }
    throw lastException;
  }

  private static InputStream attemptUrlToInputStream(URL url, Map<String, String> args)
      throws IOException {
    HttpURLConnection con = (HttpURLConnection) url.openConnection();
    con.setConnectTimeout(CONNECT_TIMEOUT_MS);
    con.setReadTimeout(READ_TIMEOUT_MS);
    if (args != null) {
      for (Map.Entry<String, String> e : args.entrySet()) {
        con.setRequestProperty(e.getKey(), e.getValue());
      }
    }
    con.connect();
    int responseCode = con.getResponseCode();
    // By default the connection follows redirects. The following block is only entered if the
    // implementation of HttpURLConnection does not perform the redirect, which depends on the
    // actual implementation (e.g., sun.net). Attention: this block allows the connection to switch
    // protocols (e.g., from HTTP to HTTPS), which is not the default behavior. See
    // https://stackoverflow.com/questions/1884230 for more information.
    if (responseCode < 400 && responseCode > 299) {
      String redirectUrl = con.getHeaderField("Location");
      URL newUrl;
      try {
        newUrl = new URL(redirectUrl);
      } catch (MalformedURLException e) {
        newUrl = new URL(url.getProtocol() + "://" + url.getHost() + redirectUrl);
      }
      return urlToInputStream(newUrl, args);
    }

    return con.getInputStream();
  }
}
