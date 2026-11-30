import com.cardlab.android.nfc.Payload;
import java.util.Arrays;
public class PayloadTest {
 static void check(boolean b){if(!b)throw new AssertionError();}
 static void reject(Runnable r){try{r.run();throw new AssertionError();}catch(IllegalArgumentException expected){}}
 public static void main(String[] args){
  byte[] m=Payload.candidate("ABC123");
  check(Arrays.equals(m,new byte[]{(byte)0xd1,1,15,0x55,4,121,111,116,111,46,105,111,47,65,66,67,49,50,51}));
  byte[] p=Payload.pack(m);check(p.length==48);check(p[0]==3 && p[1]==19 && p[21]==(byte)0xfe);
  check(Payload.candidate("A".repeat(33)).length==46);
  reject(()->Payload.candidate("A".repeat(34)));reject(()->Payload.candidate("../x"));reject(()->Payload.candidate(null));reject(()->Payload.pack(new byte[47]));reject(()->Payload.pack(new byte[0]));
  System.out.println("9 checks passed (pure Java; no Android hardware)");
 }
}
