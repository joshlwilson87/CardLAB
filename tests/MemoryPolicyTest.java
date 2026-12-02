import com.cardlab.android.nfc.*;
import java.util.Arrays;
public class MemoryPolicyTest {
 static int n; static void check(boolean b){if(!b)throw new AssertionError();n++;}
 static void reject(byte[] b){try{MemoryPolicy.message(b);throw new AssertionError();}catch(IllegalArgumentException e){n++;}}
 public static void main(String[] args){
 byte[] b=new byte[48];check(MemoryPolicy.blank(b));Arrays.fill(b,(byte)255);check(MemoryPolicy.blank(b));check(!MemoryPolicy.blank(new byte[4]));
 b=new byte[48];b[0]=3;b[2]=(byte)254;check(MemoryPolicy.blank(b));b[47]=1;check(!MemoryPolicy.blank(b));reject(b);
 byte[] m=Payload.candidate("ABC123");b=Payload.pack(m);check(!MemoryPolicy.blank(b));check(Arrays.equals(m,MemoryPolicy.message(b)));
 b[1]=47;reject(b);b[1]=(byte)255;b[2]=1;b[3]=0;reject(b);reject(new byte[48]);reject(new byte[47]);
 b=Payload.pack(Payload.candidate("A".repeat(33)));check(MemoryPolicy.message(b).length==46);
 for (byte[] empty : new byte[][] {
  {(byte) 0xd0, 0, 0}, {(byte) 0xd8, 0, 0, 0},
  {(byte) 0xc0, 0, 0, 0, 0, 0}, {(byte) 0xc8, 0, 0, 0, 0, 0, 0}
 }) {
  b = Payload.pack(empty);
  check(MemoryPolicy.blank(b));
  b[47] = 1;
  check(!MemoryPolicy.blank(b));
 }
 check(!MemoryPolicy.blank(Payload.pack(new byte[] {(byte) 0xd0, 0, 1, 42})));
 check(!MemoryPolicy.blank(Payload.pack(new byte[] {(byte) 0xd8, 0, 0, 1})));
 check(!MemoryPolicy.blank(Payload.pack(new byte[] {(byte) 0x90, 0, 0, 0x50, 0, 0})));
 check(!MemoryPolicy.blank(Payload.pack(Payload.candidate("Personal"))));
 System.out.println(n+" memory checks passed");}
}
