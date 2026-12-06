// Interoperability declarations matching SealEx 107ce08df7f9033eb5aa92e615bec066812ed24a.
package com.sanshiro.sealEx;
interface IDownloadCallback {
    void onInfoFetched(String taskId, String infoJson);
    void onProgress(String taskId, float progress, String progressText);
    void onCompleted(String taskId, String resultJson);
    void onError(String taskId, String errorMessage);
    void onCanceled(String taskId);
}
