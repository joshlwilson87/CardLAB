package com.cardlab.android.nfc;
import java.util.Arrays;
import java.util.function.Predicate;
public final class MemoryPolicy {
 enum Layout { BLANK, NDEF, CLEARED_WITH_RESIDUAL, UNSUPPORTED }

 /** A single NDEF TLV with optional NULL padding and terminator, wholly within the user area. */
 static Layout destinationLayout(byte[] bytes, Predicate<byte[]> validNdef) {
  if (blank(bytes)) return Layout.BLANK;
  if (terminatedEmptyNdef(bytes)) return Layout.CLEARED_WITH_RESIDUAL;
  if (bytes.length != 48) return Layout.UNSUPPORTED;

  int start = skipNulls(bytes, 0);
  if (start + 2 > bytes.length || bytes[start] != 3) return Layout.UNSUPPORTED;
  int length = bytes[start + 1] & 0xff;
  int end = start + 2 + length;
  if (length == 0 || end > bytes.length) return Layout.UNSUPPORTED;
  int trailing = skipNulls(bytes, end);
  // Control TLVs, additional messages and proprietary layouts are not safe to rewrite.
  if (trailing < bytes.length && bytes[trailing] != (byte) 0xfe) return Layout.UNSUPPORTED;
  return validNdef.test(Arrays.copyOfRange(bytes, start + 2, end)) ? Layout.NDEF : Layout.UNSUPPORTED;
 }

 private static int skipNulls(byte[] bytes, int start) {
  while (start < bytes.length && bytes[start] == 0) start++;
  return start;
 }

 public static byte[] message(byte[] b) {
  if(b.length!=48) throw new IllegalArgumentException("Wrong memory size");
  int p=0; while(p<b.length){int t=b[p++]&255;if(t==0)continue;if(t==254)break;if(p>=b.length)break;int n=b[p++]&255;if(n==255){if(p+2>b.length)break;n=((b[p++]&255)<<8)|(b[p++]&255);}if(p+n>b.length)break;if(t==3&&n>0)return Arrays.copyOfRange(b,p,p+n);p+=n;}
  throw new IllegalArgumentException("No supported NDEF record");
 }
 public static boolean blank(byte[] b) {
  if (b.length != 48) return false;
  if (dev.dovie.yotocopy.TagMemory.blank(b)) return true;
  int end = emptyNdefEnd(b);
  if (end < 0) return false;
  if (end < b.length && b[end] == (byte) 0xfe) end++;
  while (end < b.length) if (b[end++] != 0) return false;
  return true;
 }

 // An explicit terminator separates an empty NDEF area from any remaining physical bytes.
 // Callers must still obtain permission before replacing those bytes.
 static boolean terminatedEmptyNdef(byte[] b) {
  return emptyTerminator(b) >= 0;
 }

 static boolean logicallyEmptyNdef(byte[] b) {
  return emptyNdefEnd(b) >= 0 && (blank(b) || terminatedEmptyNdef(b));
 }

 static boolean residualAfterEmptyNdef(byte[] b) {
  int end = emptyTerminator(b);
  if (end < 0) return false;
  while (++end < b.length) if (b[end] != 0) return true;
  return false;
 }

 private static int emptyTerminator(byte[] b) {
  int end = emptyNdefEnd(b);
  if (end < 0) return -1;
  end = skipNulls(b, end);
  return end < b.length && b[end] == (byte) 0xfe ? end : -1;
 }

 private static int emptyNdefEnd(byte[] b) {
  if (b.length != 48) return -1;
  int offset = 0;
  while (offset < b.length && b[offset] == 0) offset++;
  if (offset + 2 > b.length || b[offset++] != 3) return -1;
  int length = b[offset++] & 0xff;
  if (length == 0) return offset;
  if (offset + length > b.length) return -1;

  // A preformatted blank tag can also contain one NFC Forum TNF_EMPTY record.
  int encodedLength = switch (b[offset] & 0xff) {
   case 0xd0 -> 3; // Single record, short payload length.
   case 0xd8 -> 4; // Short payload length and explicit zero ID length.
   case 0xc0 -> 6; // Single record, four-byte payload length.
   case 0xc8 -> 7; // Four-byte payload length and explicit zero ID length.
   default -> -1;
  };
  if (length != encodedLength) return -1;
  int end = offset + length;
  while (++offset < end) if (b[offset] != 0) return -1;
  return end;
 }
}
