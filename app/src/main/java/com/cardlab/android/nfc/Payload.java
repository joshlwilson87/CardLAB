package com.cardlab.android.nfc;
import java.nio.charset.StandardCharsets;
/** Experimental direct-link encoder. No Android dependency; no physical writes. */
public final class Payload {
 public static byte[] candidate(String cardId) {
  if(cardId==null || !cardId.matches("[A-Za-z0-9]+")) throw new IllegalArgumentException("Unsupported card ID");
  byte[] path=("yoto.io/"+cardId).getBytes(StandardCharsets.US_ASCII);
  if(path.length+5>46) throw new IllegalArgumentException("Link exceeds card capacity");
  byte[] out=new byte[path.length+5];
  out[0]=(byte)0xD1; out[1]=1; out[2]=(byte)(path.length+1); out[3]=0x55; out[4]=4;
  System.arraycopy(path,0,out,5,path.length); return out;
 }
 public static byte[] pack(byte[] message) {
  if(message==null || message.length==0 || message.length>46) throw new IllegalArgumentException("Invalid NDEF length");
  return dev.dovie.yotocopy.TagMemory.pack(message);
 }
 private Payload(){}
}
