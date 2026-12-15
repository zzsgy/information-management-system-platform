package com.company.platform.storage;

import com.company.platform.*;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import java.util.jar.JarFile;

/** 独立PDF子进程边界；仅领域受控阅读服务可调用，内部路径不进入HTTP响应。 */
public final class PdfRenderClient {
    /** 缓冲与水印输入上限，超过上限不会转交客户端。 */
    private static final int MAX_PAGE_BYTES=32*1024*1024;
    /** 由部署管理员配置的可信 Java、工作器和私有临时目录。 */
    private final Path java,worker,privateTemp;
    private final Duration deadline;
    /** 执行器必须是绝对路径；超时时间上限 60 秒，不能由网页参数扩大。 */
    public PdfRenderClient(Path java,Path worker,Path privateTemp,Duration deadline) {
        if(!java.isAbsolute() || !worker.isAbsolute() || !privateTemp.isAbsolute() || deadline.isZero() || deadline.isNegative() || deadline.compareTo(Duration.ofSeconds(60))>0) throw SystemFailure.READING_RUNTIME_UNAVAILABLE.fault();
        this.java=java.normalize(); this.worker=worker.normalize(); this.privateTemp=privateTemp.normalize(); this.deadline=deadline;
    }
    /** 绑定固定源摘要并生成本人水印图；调用前后都需要领域授权，读取时不得返回原 PDF。 */
    public byte[] render(Path source,String expectedHash,int page,int dpi,WatermarkedPage.Stamp stamp) {
        return WatermarkedPage.render(renderPage(source,expectedHash,page,dpi),stamp);
    }
    /** 公盘受控页不默认增加个人水印；仍只返回PNG，不交付原PDF。 */
    public byte[] renderPage(Path source,String expectedHash,int page,int dpi) { return execute(source,expectedHash,List.of(Integer.toString(page),Integer.toString(dpi)),MAX_PAGE_BYTES); }
    /** 页数由同一隔离进程核验，禁止在主服务解析不可信PDF结构。 */
    public int pageCount(Path source,String expectedHash) {
        return parsePageCount(execute(source,expectedHash,List.of("info"),4096));
    }
    /** 公盘由存储服务在解析前后独立复核两份原件，避免再读两遍主文件。 */
    int drivePageCount(Supplier<Path> verifiedSource, boolean image) {
        return parsePageCount(execute(verifiedSource,List.of(image ? "image-info" : "info"),4096));
    }
    byte[] drivePage(Supplier<Path> verifiedSource, boolean image, int page) {
        return drivePage(verifiedSource,image,page,120);
    }
    byte[] drivePage(Supplier<Path> verifiedSource,boolean image,int page,int dpi) {
        String number=Integer.toString(page);
        return execute(verifiedSource,image ? List.of("image-page",number) : List.of(number,Integer.toString(dpi)),MAX_PAGE_BYTES);
    }
    private int parsePageCount(byte[] output) {
        try { var data=Crypto.JSON.readValue(output,Map.class); return Inputs.integer(data.get("pageCount"),0,1,10000); }
        catch(RuntimeException e) { throw SystemFailure.RENDER_OUTPUT_INVALID.fault(e); }
    }
    /** 图片也在同一受限进程解析；TIFF多页保留页序，输出不携带原图元数据。 */
    public int imagePageCount(Path source,String expectedHash) {
        return parsePageCount(execute(source,expectedHash,List.of("image-info"),4096));
    }
    public byte[] renderImagePage(Path source,String expectedHash,int page) {return execute(source,expectedHash,List.of("image-page",Integer.toString(page)),MAX_PAGE_BYTES);}
    /** 导出计划只写入服务私有目录；最多128MiB输出，失败不返回部分PDF。 */
    public byte[] exportPdf(Path source,String expectedHash,Properties plan) {
        Path file=null;
        try {file=Files.createTempFile(privateTemp,"export-plan-",".properties");PrivateFiles.restrict(file);try(Writer writer=Files.newBufferedWriter(file)){plan.store(writer,"服务端冻结的个人水印使用计划");}return execute(source,expectedHash,List.of("export",file.toString()),128*1024*1024);}
        catch(IOException failure) {throw SystemFailure.RENDER_FAILED.fault(failure);}
        finally {if(file!=null) try{Files.deleteIfExists(file);}catch(IOException ignored){/* 私有计划由运维核查，不交给浏览器。 */}}
    }
    /** 固定源摘要、受限进程与输出上限的公共执行边界。 */
    private byte[] execute(Path source,String expectedHash,List<String> arguments,int outputLimit) {
        UploadRules.sha(expectedHash);
        validateSource(source);
        Runnable verify=()->{
            if(!Crypto.equal(fileHash(source),expectedHash)) throw SystemFailure.STORAGE_INTEGRITY_FAILED.fault();
        };
        verify.run();
        return executeChecked(source,verify,arguments,outputLimit);
    }
    private void validateSource(Path source) {
        if(!source.isAbsolute() || !Files.isRegularFile(source,LinkOption.NOFOLLOW_LINKS)) throw SystemFailure.STORAGE_UNAVAILABLE.fault();
        if(!Files.isRegularFile(java,LinkOption.NOFOLLOW_LINKS) || !Files.isRegularFile(worker,LinkOption.NOFOLLOW_LINKS) || !Files.isDirectory(privateTemp,LinkOption.NOFOLLOW_LINKS)) throw SystemFailure.READING_RUNTIME_UNAVAILABLE.fault();
        try { if(Files.size(source)>1073741824L) throw new ApiFault(413,"FILE_TOO_LARGE","文档超过解析大小上限，请减少文件大小后重试"); } catch(IOException error) { throw SystemFailure.RENDER_FAILED.fault(error); }
        for(Path node=source;node!=null;node=node.getParent()) if(Files.isSymbolicLink(node)) throw SystemFailure.READING_RUNTIME_UNAVAILABLE.fault();
        for(Path trusted:List.of(java,worker,privateTemp)) for(Path node=trusted;node!=null;node=node.getParent()) if(Files.isSymbolicLink(node)) throw SystemFailure.READING_RUNTIME_UNAVAILABLE.fault();
    }
    /** 校验器每次都重新读取文件。解析期间任一副本损坏或路径变化时丢弃输出。 */
    private byte[] execute(Supplier<Path> verifiedSource,List<String> arguments,int outputLimit) {
        Path source=verifiedSource.get();
        validateSource(source);
        return executeChecked(source,()->{
            if(!source.equals(verifiedSource.get())) throw SystemFailure.STORAGE_INTEGRITY_FAILED.fault();
        },arguments,outputLimit);
    }
    private Process start(Path source,List<String> arguments) throws IOException {
        // 参数直接传递给操作系统，不经过 shell；子进程堆和运行时间有独立上限。
        List<String> command=new ArrayList<>(List.of(java.toString(),"-Xmx256m"));
        // 单页进程很快退出，减少启动阶段的编译开销。长时间运行的导出保留完整 JIT 优化。
        if(!Set.of("export","book").contains(arguments.getFirst())) command.add("-XX:TieredStopAtLevel=1");
        command.addAll(List.of("-Djava.awt.headless=true","-Djava.io.tmpdir="+privateTemp,"-jar",worker.toString(),source.toString()));
        command.addAll(arguments);
        ProcessBuilder builder=new ProcessBuilder(command)
            .directory(privateTemp.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
        // 子进程不得继承数据库口令、服务凭据或业务配置；仅保留 Windows 启动必需项和私有临时目录。
        String windowsRoot=System.getenv("SystemRoot"); builder.environment().clear();
        if(windowsRoot!=null) builder.environment().put("SystemRoot",windowsRoot);
        builder.environment().put("TEMP",privateTemp.toString()); builder.environment().put("TMP",privateTemp.toString());
        return builder.start();
    }

    /** 新版工作器按文档保持隔离进程。旧工作器继续生成标准 PNG，升级后可补齐缩略图。 */
    boolean supportsBook() {
        try(var jar=new JarFile(worker.toFile())) {
            return jar.getEntry("com/company/render/PdfBookWorker.class")!=null;
        } catch(IOException failure) { throw SystemFailure.READING_RUNTIME_UNAVAILABLE.fault(failure); }
    }

    record Images(byte[] thumb,byte[] quick,byte[] png) {
        Images(byte[] png) { this(new byte[0],new byte[0],png); }
    }

    final class Book implements AutoCloseable {
        private final Process process;
        private final DataInputStream input;
        private final DataOutputStream commands;
        private final ExecutorService reader=Executors.newSingleThreadExecutor();

        Book(Path source) {
            validateSource(source);
            try {process=start(source,List.of("book"));}
            catch(IOException failure) {throw SystemFailure.RENDER_FAILED.fault(failure);}
            input=new DataInputStream(new BufferedInputStream(process.getInputStream()));
            commands=new DataOutputStream(process.getOutputStream());
        }
        int count() {
            int pages=receive(input::readInt);
            if(pages<1 || pages>10000) throw SystemFailure.RENDER_OUTPUT_INVALID.fault();
            return pages;
        }
        Images page(int page) {
            return receive(()->{
                commands.writeInt(page);
                commands.flush();
                return new Images(readImage(4*1024*1024),readImage(8*1024*1024),readImage(MAX_PAGE_BYTES));
            });
        }
        private byte[] readImage(int limit) throws IOException {
            int size=input.readInt();
            if(size<=0 || size>limit) throw new IOException("无效的页图长度");
            byte[] image=new byte[size];
            input.readFully(image);
            return image;
        }
        /** 针对单页设置超时，进程失效时只丢弃当前批次，已完成页面可继续使用。 */
        private <T> T receive(Callable<T> work) {
            try {return reader.submit(work).get(deadline.toMillis(),TimeUnit.MILLISECONDS);}
            catch(TimeoutException e) {throw SystemFailure.RENDER_TIMEOUT.fault(e);}
            catch(InterruptedException e) {Thread.currentThread().interrupt();throw SystemFailure.RENDER_FAILED.fault(e);}
            catch(ExecutionException e) {throw SystemFailure.RENDER_FAILED.fault(e);}
        }
        @Override public void close() {
            try {commands.writeInt(0);commands.close();}
            catch(IOException ignored) { /* 工作器可能已经退出。 */ }
            try {if(!process.waitFor(500,TimeUnit.MILLISECONDS)) process.destroyForcibly();}
            catch(InterruptedException e) {process.destroyForcibly();Thread.currentThread().interrupt();}
            reader.shutdownNow();
            try {input.close();} catch(IOException ignored) { /* 子进程已结束。 */ }
        }
    }

    private byte[] executeChecked(Path source,Runnable recheck,List<String> arguments,int outputLimit) {
        Process process=null; ExecutorService reader=Executors.newSingleThreadExecutor();
        try {
            process=start(source,arguments);
            Process running=process;
            Future<byte[]> result=reader.submit(()-> {
                byte[] data=running.getInputStream().readNBytes(outputLimit+1);
                if(data.length>outputLimit) { running.destroyForcibly(); throw SystemFailure.RENDER_OUTPUT_INVALID.fault(); }
                return data;
            });
            if(!process.waitFor(deadline.toMillis(),TimeUnit.MILLISECONDS)) throw SystemFailure.RENDER_TIMEOUT.fault();
            if(process.exitValue()!=0) throw SystemFailure.RENDER_FAILED.fault();
            byte[] png=result.get(1,TimeUnit.SECONDS);
            recheck.run();
            return png;
        } catch(ApiFault fault) { throw fault; }
        catch(InterruptedException error) { Thread.currentThread().interrupt(); throw SystemFailure.RENDER_FAILED.fault(error); }
        catch(ExecutionException error) { if(error.getCause() instanceof ApiFault fault) throw fault; throw SystemFailure.RENDER_FAILED.fault(error); }
        catch(Exception error) { throw SystemFailure.RENDER_FAILED.fault(error); }
        finally {
            if(process!=null) { process.destroyForcibly(); try { process.getInputStream().close(); } catch(IOException ignored) { } }
            reader.shutdownNow();
        }
    }
    /** 固定大小缓冲计算原件版本摘要；不得记录原始文件内容或路径。 */
    private String fileHash(Path source) {
        try(InputStream input=Files.newInputStream(source)) {
            MessageDigest digest=MessageDigest.getInstance("SHA-256"); byte[] block=new byte[65536]; int n;
            while((n=input.read(block))!=-1) digest.update(block,0,n);
            return HexFormat.of().formatHex(digest.digest());
        } catch(IOException | GeneralSecurityException error) { throw SystemFailure.RENDER_FAILED.fault(error); }
    }
}
