// Interoperability declarations matching SealEx 107ce08df7f9033eb5aa92e615bec066812ed24a.
package com.sanshiro.sealEx;
import com.sanshiro.sealEx.IDownloadCallback;
interface IExternalDownloadService {
    String requestDownload(String url, String presetName);
    String requestDownloadWithConfig(String url, String configJson);
    void cancelDownload(String taskId);
    String getPresets();
    String getDefaultConfig();
    void registerCallback(IDownloadCallback callback);
    void unregisterCallback(IDownloadCallback callback);
}
