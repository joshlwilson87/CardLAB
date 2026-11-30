package com.cardlab.android;
public final class VersionOrder {
 public static boolean valid(String s){return s!=null && s.matches("(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})");}
 public static int compare(String a,String b){if(!valid(a)||!valid(b))throw new IllegalArgumentException("Stable version required");String[] x=a.split("\\."),y=b.split("\\.");for(int i=0;i<3;i++){int c=Integer.compare(Integer.parseInt(x[i]),Integer.parseInt(y[i]));if(c!=0)return c;}return 0;}
}
