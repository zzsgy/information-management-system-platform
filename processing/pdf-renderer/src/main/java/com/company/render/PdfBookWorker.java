package com.company.render;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.apache.pdfbox.Loader;

/** 独立进程只打开一份文档。标准输入仅接收页码，标准输出依次交付页数和带长度的三档图像。 */
final class PdfBookWorker {
    private PdfBookWorker() {}

    static void run(Path file) throws IOException {
        if(!file.isAbsolute() || !Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)
            || Files.size(file)>1073741824L) throw new IOException("无效的 PDF");
        for(Path p=file;p!=null;p=p.getParent()) if(Files.isSymbolicLink(p)) throw new IOException("路径包含链接");
        try(var pdf=Loader.loadPDF(file.toFile())) {
            int count=pdf.getNumberOfPages();
            if(pdf.isEncrypted() || count<1 || count>10000) throw new IOException("页数无效或文件加密");
            var commands=new DataInputStream(System.in);
            var output=new DataOutputStream(new BufferedOutputStream(System.out));
            output.writeInt(count);
            output.flush();
            for(int number=commands.readInt();number!=0;number=commands.readInt()) {
                if(number<1 || number>count) throw new IOException("页码无效");
                BufferedImage page=PdfPageWorker.render(pdf,number,120);
                write(output,page,176);
                write(output,page,720);
                write(output,page,0);
                output.flush();
            }
        }
    }

    /** 缩略图和快速预览适配屏幕宽度，标准图保留原有无损 PNG 和分辨率。 */
    private static void write(DataOutputStream out,BufferedImage page,int width) throws IOException {
        BufferedImage image=page;
        if(width>0 && page.getWidth()>width) {
            int height=Math.max(1,Math.round((float)page.getHeight()*width/page.getWidth()));
            image=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
            Graphics2D g=image.createGraphics();
            try {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(page,0,0,width,height,null);
            } finally {g.dispose();}
        }
        var bytes=new ByteArrayOutputStream();
        try(var stream=new MemoryCacheImageOutputStream(bytes)) {
            if(!ImageIO.write(image,width==0?"png":"jpeg",stream)) throw new IOException("无法编码");
        }
        out.writeInt(bytes.size());
        bytes.writeTo(out);
    }
}
