package com.company.platform.storage;

import com.company.platform.*;
import org.springframework.stereotype.Component;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** 公盘无水印页图私有存储。仅在阅读服务验证了文档、版本和人员后才允许交付。 */
@Component
public final class DrivePdfPages {
    private final Sql db;
    private final ReadingRuntime runtime;
    private final StorageFiles files;
    private UUID instance;
    private final Map<UUID,Boolean> priority=Collections.synchronizedMap(new LinkedHashMap<>());
    private volatile long idleAfter;
    private volatile boolean warming;

    /** 标准图无损，快速预览和导航缩略图仅用作较小的显示层。 */
    record Page(int count,PdfRenderClient.Images images,String stamp,boolean recheck) {
        byte[] png(){return images.png();}
    }
    DrivePdfPages(Sql db,ReadingRuntime runtime,StorageFiles files) {
        this.db=db;this.runtime=runtime;this.files=files;
    }

    /** 一份页图只读一次并验证数据库中的可信摘要，损坏或缺失便丢弃索引，按需重新生成。 */
    Page get(UUID version,String sha,int number) {
        var row=db.one("""
            SELECT p.*,v.page_count,coalesce(v.checked_at,v.requested_at)<now()-interval '1 day'
                OR v.last_error='STORAGE_INTEGRITY_FAILED' AS recheck
            FROM drive.pdf_page p JOIN drive.pdf_preview v USING(version_id)
            WHERE p.version_id=? AND v.source_sha=? AND p.page_no=?
            """,version,sha,number);
        if(row==null) return null;
        UUID key=(UUID)row.get("storage_key");
        Path path=root().resolve(key.toString());
        try {
            if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) || Files.size(path)!=(int)row.get("byte_size"))
                throw new IOException("预览文件缺失或大小改变");
            byte[] data=Files.readAllBytes(path);
            if(!Crypto.equal(digest(data),(String)row.get("digest"))) throw new IOException("预览摘要不一致");
            var input=new DataInputStream(new ByteArrayInputStream(data));
            var images=new PdfRenderClient.Images(input.readNBytes(input.readInt()),input.readNBytes(input.readInt()),input.readAllBytes());
            return new Page((int)row.get("page_count"),images,(String)row.get("source_stamp"),Boolean.TRUE.equals(row.get("recheck")));
        } catch(IOException failure) {
            remove(key);
            return null;
        }
    }

    /** 复用页图时同时比较两份原件的文件标识。时间、文件标识变化后必须重算两个摘要。 */
    void checkSource(Map<String,Object> source,Page saved,int number) {
        var store=files.get();
        String key=(String)source.get("storage_key");
        long size=((Number)source.get("byte_size")).longValue();
        String stamp=store.pdfStamp(key,size);
        // 即使后台暂停，超过一天或上次复核失败的版本也必须通过完整校验。
        if(saved.recheck || !stamp.equals(saved.stamp)) {
            store.verifiedPdf(key,size,(String)source.get("sha256"));
            db.update("UPDATE drive.pdf_preview SET checked_at=now() WHERE version_id=?",source.get("version_id"));
            db.update("UPDATE drive.pdf_page SET source_stamp=? WHERE version_id=? AND page_no=? AND source_stamp=?",
                stamp,source.get("version_id"),number,saved.stamp);
        }
    }

    /** 按需渲染与后台准备共用同一份版本记录。 */
    void register(UUID version,String sha,int count) {
        db.update("""
            INSERT INTO drive.pdf_preview(version_id,source_sha,page_count) VALUES(?,?,?)
            ON CONFLICT(version_id) DO UPDATE SET page_count=excluded.page_count
            WHERE drive.pdf_preview.source_sha=excluded.source_sha AND drive.pdf_preview.page_count IS NULL
            """,version,sha,count);
    }

    /** 先在私有目录完整写入，再发布随机键；并发生成同一页时只保留一份。 */
    void save(UUID version,int number,String stamp,PdfRenderClient.Images images) {
        Path directory=root();
        UUID key=UUID.randomUUID();
        Path output=directory.resolve(key.toString());
        boolean kept=false;
        try {
            // 留出至少 1 GiB，避免可重建的预览挤满应用所在磁盘。
            if(Files.getFileStore(directory).getUsableSpace()<1073741824L)
                throw new ApiFault(503,"PREVIEW_DISK_LOW","预览目录可用空间不足");
            var buffer=new ByteArrayOutputStream();
            try(var stream=new DataOutputStream(buffer)) {
                stream.writeInt(images.thumb().length);stream.write(images.thumb());
                stream.writeInt(images.quick().length);stream.write(images.quick());
                stream.write(images.png());
            }
            byte[] data=buffer.toByteArray();
            Files.write(output,data,StandardOpenOption.CREATE_NEW);
            kept=db.update("""
                INSERT INTO drive.pdf_page(version_id,page_no,storage_key,digest,source_stamp,byte_size,layered)
                VALUES(?,?,?,?,?,?,?) ON CONFLICT(version_id,page_no) DO NOTHING
                """,version,number,key,digest(data),stamp,data.length,images.quick().length>0)==1;
        } catch(IOException failure) {throw SystemFailure.STORAGE_WRITE_FAILED.fault(failure);}
        finally {if(!kept) deleteFile(output);}
    }

    /** 前台已得到真实页图，缓存不可写不应导致一次已授权的阅读失败。 */
    void remember(Map<String,Object> row,int page,int count,String stamp,byte[] png,UUID request) {
        try {
            UUID version=(UUID)row.get("version_id");
            register(version,(String)row.get("sha256"),count);
            save(version,page,stamp,new PdfRenderClient.Images(png));
        } catch(RuntimeException failure) {
            FailureDiagnostics.log(request,"DRIVE_PDF_CACHE",ApiErrors.classify(failure));
        }
    }

    /** 删除目标永远是预览分区内的服务端随机键，不会操作原件目录。 */
    void remove(UUID key) {
        Path path=root().resolve(key.toString());
        deleteFile(path);
        db.update("DELETE FROM drive.pdf_page WHERE storage_key=?",key);
    }
    private void deleteFile(Path path) {
        try {Files.deleteIfExists(path);}
        catch(IOException failure) {throw SystemFailure.STORAGE_WRITE_FAILED.fault(failure);}
    }
    synchronized Path root() {
        if(instance==null) instance=(UUID)db.required("SELECT id FROM platform_meta.instance").get("id");
        return runtime.previewRoot(instance);
    }
    private String digest(byte[] data) {
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
        catch(NoSuchAlgorithmException e) {throw new IllegalStateException(e);}
    }

    /** 目录列表仅调整后台队列顺序，不能取得任何正文。 */
    void offer(List<Map<String,Object>> rows) {
        synchronized(priority) {
            boolean wasEmpty=priority.isEmpty();
            for(var row:rows) {
                if(priority.size()>=20) break;
                if("application/pdf".equals(row.get("media_type"))) priority.put((UUID)row.get("version_id"),true);
            }
            if(wasEmpty && !priority.isEmpty()) idleAfter=System.nanoTime()+800_000_000L;
        }
    }
    UUID nextPriority() {
        synchronized(priority) {
            if(priority.isEmpty()) return null;
            var first=priority.keySet().iterator();
            UUID version=first.next();first.remove();return version;
        }
    }
    boolean open(UUID version) {
        priority.remove(version);
        idleAfter=System.nanoTime()+2_000_000_000L;
        return !warming;
    }
    boolean idle(){return System.nanoTime()>=idleAfter;}
    void warming(boolean active){warming=active;}
}
