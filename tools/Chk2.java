import javax.tools.*; import java.util.*;
/**
 * 語法 / 型別檢查（沒有 MC 本體也能跑）：java -Dout=/tmp/out tools/Chk2.java <檔案...>
 * 找不到 MC / NeoForge class 的錯誤全部略過；-XDshould-stop 讓 javac 在找不到 class 之後繼續做型別檢查，
 * 才抓得到「record 裡同名方法遮住外層靜態方法」這類錯誤。找不到「小寫開頭的變數」（自己打錯的變數名）也會印出來。「method does not override」單獨檢查 payload 時是誤報。
 */
public class Chk2 { public static void main(String[] a){ JavaCompiler c=ToolProvider.getSystemJavaCompiler();
 DiagnosticCollector<JavaFileObject> d=new DiagnosticCollector<>(); var fm=c.getStandardFileManager(d,null,null);
 c.getTask(null,fm,d,List.of("-Xmaxerrs","100000000","-XDshould-stop.ifError=FLOW","-XDshould-stop.ifNoError=FLOW","-proc:none","-encoding","UTF-8","-d",System.getProperty("out","/tmp/chk_out")),null,fm.getJavaFileObjectsFromStrings(Arrays.asList(a))).call();
 for(var x:d.getDiagnostics()){ String m=x.getMessage(null); if(x.getKind()!=Diagnostic.Kind.ERROR) continue;
   // 找不到小寫開頭的變數 = 自己打錯的區域變數 / 欄位（MC class 找不到時報的是大寫開頭的類別名），照樣印出
   if(m.contains("cannot find symbol") && m.matches("(?s).*symbol:\\s+variable [a-z].*")) { System.out.println(x.getSource().getName()+":"+x.getLineNumber()+" [missing var] "+m.replace("\n"," ")); continue; }
   if(!m.contains("cannot find symbol")
   && !m.contains("does not exist") && !m.contains("cannot access")) System.out.println(x.getSource().getName()+":"+x.getLineNumber()+" "+m.split("\n")[0]); }
 System.out.println("done"); } }
