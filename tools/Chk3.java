import javax.tools.*; import java.util.*; import java.nio.file.*;
/**
 * 找「用到但沒 import」的 class：java -Dout=/tmp/out tools/Chk3.java <檔案...>（在 repo 根目錄執行）
 * 只看你傳進來的檔案的輸出（-sourcepath 會把舊檔也拉進來，舊檔的 import xxx.* 會誤報）。
 * 「沒有 import Type」是誤報（CustomPacketPayload.Type 是繼承來的）。
 */
public class Chk3 { public static void main(String[] a) throws Exception { JavaCompiler c=ToolProvider.getSystemJavaCompiler();
 DiagnosticCollector<JavaFileObject> d=new DiagnosticCollector<>(); var fm=c.getStandardFileManager(d,null,null);
 c.getTask(null,fm,d,List.of("-Xmaxerrs","100000000","-XDshould-stop.ifError=FLOW","-proc:none","-encoding","UTF-8","-sourcepath","src/main/java","-d",System.getProperty("out","/tmp/chk_out")),null,fm.getJavaFileObjectsFromStrings(Arrays.asList(a))).call();
 Set<String> seen=new TreeSet<>();
 for(var x:d.getDiagnostics()){ if(x.getKind()!=Diagnostic.Kind.ERROR||x.getSource()==null) continue; String m=x.getMessage(null);
  if(!m.contains("cannot find symbol")) continue; var mm=java.util.regex.Pattern.compile("symbol:\\s+class (\\w+)").matcher(m); if(!mm.find()) continue;
  String cls=mm.group(1); if(cls.equals("Type")) continue; String src=Files.readString(Path.of(x.getSource().toUri()));
  if(src.matches("(?s).*import [\\w.]+\\."+cls+";.*")) continue;
  seen.add(x.getSource().getName()+":"+x.getLineNumber()+" 沒有 import "+cls); }
 seen.forEach(System.out::println); System.out.println("done"); } }
