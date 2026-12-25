package p;
import android.app.*; import android.content.pm.*; import android.os.*; import android.util.Log;
public class M extends Activity {
  static String d(PackageInfo i) { return i == null ? "no info" : "signingInfo=" + (i.signingInfo == null ? "null" : i.signingInfo.getApkContentsSigners() == null ? "no signers" : i.signingInfo.getApkContentsSigners().length + " #" + i.signingInfo.getApkContentsSigners()[0].hashCode()) + " signatures=" + (i.signatures == null ? "null" : i.signatures.length + " #" + i.signatures[0].hashCode()); }
  public void onCreate(Bundle b) { super.onCreate(b); PackageManager pm = getPackageManager(); String f = getExternalFilesDir(null) + "/v.apk";
    int N = PackageManager.GET_SIGNING_CERTIFICATES, O = PackageManager.GET_SIGNATURES;
    Log.i("PROBE", "SDK " + Build.VERSION.SDK_INT + " exists " + new java.io.File(f).exists());
    Log.i("PROBE", "file, new flag:  " + d(pm.getPackageArchiveInfo(f, N))); Log.i("PROBE", "file, old flag:  " + d(pm.getPackageArchiveInfo(f, O))); Log.i("PROBE", "file, both:      " + d(pm.getPackageArchiveInfo(f, N | O)));
    try { Log.i("PROBE", "installed, both: " + d(pm.getPackageInfo("com.ashesremain.velox", N | O))); } catch (Exception e) { Log.i("PROBE", e.toString()); } }
}
