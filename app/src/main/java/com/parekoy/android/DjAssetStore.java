package com.parekoy.android;

import android.content.Context;
import java.io.*;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Decrypts authenticated DJ clips into private cache. Input: nonce[12], tag[16], ciphertext; AES-256-GCM. */
final class DjAssetStore {
 private DjAssetStore() {}
 // Deliberately split/obfuscated: casual extraction deterrent only, not reverse-engineering protection.
 private static final int[] K0={0x31,0x9a,0x04,0xc1,0x52,0xef,0x7b,0x28};
 private static final int[] K1={0x66,0x0d,0x93,0xa7,0x4c,0x11,0xbe,0x5f};
 private static final int[] K2={0x80,0x25,0xda,0x47,0x19,0x73,0x3c,0xe2};
 private static final int[] K3={0x9f,0x08,0x61,0xb5,0xd4,0x2a,0x7e,0xc0};
 private static byte[] key(){ int[][] p={K0,K1,K2,K3}; byte[] k=new byte[32]; int n=0; for(int[] a:p) for(int v:a) k[n++]=(byte)v; return k; }
 static File decrypt(Context c,String assetPath) throws Exception {
  byte[] all; try(InputStream in=c.getAssets().open(assetPath);ByteArrayOutputStream b=new ByteArrayOutputStream()){byte[] x=new byte[8192];int n;while((n=in.read(x))>0){b.write(x,0,n);if(b.size()>16*1024*1024)throw new IOException("DJ clip too large");}all=b.toByteArray();}
  if(all.length<28)throw new IOException("bad DJ clip"); byte[] n=Arrays.copyOfRange(all,0,12), ct=Arrays.copyOfRange(all,12,all.length);
  Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(key(),"AES"),new GCMParameterSpec(128,n)); byte[] plain=cipher.doFinal(ct);
  File out=File.createTempFile("dj-clip-", ".ogg", c.getCacheDir());
  boolean complete=false;
  try {
   try(FileOutputStream f=new FileOutputStream(out)) { f.write(plain); }
   complete=true;
   return out;
  } finally { if(!complete) out.delete(); }
 }
}
