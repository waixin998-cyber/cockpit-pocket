package io.cockpit.pocket;
import java.net.*;
import java.io.*;
import java.util.concurrent.*;
public class AuthSmoke {
 static void check(boolean ok){if(!ok)throw new AssertionError();}
 static String send(String state)throws Exception{try(Socket s=new Socket("127.0.0.1",1455)){s.setSoTimeout(4000);s.getOutputStream().write(("GET /auth/callback?code=fake&state="+state+" HTTP/1.1\r\nHost: localhost:1455\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));return Bridge.line(s.getInputStream());}}
 public static void main(String[] args)throws Exception{
 check(BrowserAuth.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk").equals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"));
 check(BrowserAuth.parse("/auth/callback?code=fake&state=x&state=x","x")==null);
 check(BrowserAuth.parse("/auth/callback?error=access_denied&state=x","x").isEmpty());
 try(BrowserAuth b=new BrowserAuth("test")){check(!b.url.contains(b.verifier)&&b.url.contains("code_challenge_method=S256"));
 FutureTask<String> f=new FutureTask<>(()->{String code=b.await(System.nanoTime()+5000000000L);b.finish(true);return code;});new Thread(f).start();check(send("wrong").contains("400"));check(send(b.state).contains("200"));check(f.get().equals("fake"));check(b.server.isClosed());}
 System.out.println("PASS: RFC 7636 S256, state, rejection, callback, cleanup");}
}
