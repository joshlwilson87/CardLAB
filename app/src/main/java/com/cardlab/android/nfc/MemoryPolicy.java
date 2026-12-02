package com.cardlab.android.nfc;
import java.util.Arrays;
public final class MemoryPolicy {
 public static byte[] message(byte[] b) {
  if(b.length!=48) throw new IllegalArgumentException("Wrong memory size");
  int p=0; while(p<b.length){int t=b[p++]&255;if(t==0)continue;if(t==254)break;if(p>=b.length)break;int n=b[p++]&255;if(n==255){if(p+2>b.length)break;n=((b[p++]&255)<<8)|(b[p++]&255);}if(p+n>b.length)break;if(t==3&&n>0)return Arrays.copyOfRange(b,p,p+n);p+=n;}
  throw new IllegalArgumentException("No supported NDEF record");
 }
 public static boolean blank(byte[] b) {
  if (b.length != 48) return false;
  if (dev.dovie.yotocopy.TagMemory.blank(b)) return true;

  // A preformatted blank tag can contain one NFC Forum TNF_EMPTY record.
  // Require a complete empty record and allow only its terminator and zero padding.
  int offset = 0;
  while (offset < b.length && b[offset] == 0) offset++;
  if (offset + 3 > b.length || b[offset++] != 3) return false;
  int length = b[offset++] & 0xff;
  int encodedLength = switch (b[offset] & 0xff) {
   case 0xd0 -> 3; // Single record, short payload length.
   case 0xd8 -> 4; // Short payload length and explicit zero ID length.
   case 0xc0 -> 6; // Single record, four-byte payload length.
   case 0xc8 -> 7; // Four-byte payload length and explicit zero ID length.
   default -> -1;
  };
  if (length != encodedLength || offset + length > b.length) return false;
  int end = offset + length;
  while (++offset < end) if (b[offset] != 0) return false;
  if (offset < b.length && b[offset] == (byte) 0xfe) offset++;
  while (offset < b.length) if (b[offset++] != 0) return false;
  return true;
 }
}
