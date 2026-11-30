package com.cardlab.android.nfc;
import java.util.Arrays;
public final class MemoryPolicy {
 public static byte[] message(byte[] b) {
  if(b.length!=48) throw new IllegalArgumentException("Wrong memory size");
  int p=0; while(p<b.length){int t=b[p++]&255;if(t==0)continue;if(t==254)break;if(p>=b.length)break;int n=b[p++]&255;if(n==255){if(p+2>b.length)break;n=((b[p++]&255)<<8)|(b[p++]&255);}if(p+n>b.length)break;if(t==3&&n>0)return Arrays.copyOfRange(b,p,p+n);p+=n;}
  throw new IllegalArgumentException("No supported NDEF record");
 }
 public static boolean blank(byte[] b) {
  return b.length == 48 && dev.dovie.yotocopy.TagMemory.blank(b);
 }
}
