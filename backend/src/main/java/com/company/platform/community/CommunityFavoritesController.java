package com.company.platform.community;

import com.company.platform.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

/** 本人收藏入口。统一过滤器校验会话，所有写请求还需同源 CSRF 凭据。 */
@RestController
@RequestMapping("/api/v1/community/emoji-favorites")
public class CommunityFavoritesController {
    private final CommunityFavorites favorites;
    public CommunityFavoritesController(CommunityFavorites favorites) { this.favorites = favorites; }

    /** 只列出当前登录员工自己的内置表情和图片标识，不接收账号参数。 */
    @GetMapping
    public Map<String,Object> list(@RequestAttribute(HttpBoundary.ACTOR) Actor actor,
                                   @RequestParam Map<String,String> params, HttpServletRequest request) {
        Inputs.only(params);
        return ok(favorites.list(actor), request);
    }

    /** 收藏内置表情；不支持的符号返回 400。 */
    @PutMapping("/{symbol}")
    public Map<String,Object> add(@RequestAttribute(HttpBoundary.ACTOR) Actor actor, @PathVariable String symbol,
                                  @RequestBody(required=false) Map<String,Object> body, HttpServletRequest request) {
        if (body != null) Inputs.only(body);
        return ok(favorites.select(actor, symbol, true), request);
    }

    /** 取消自己的内置表情收藏，重复取消返回相同状态。 */
    @DeleteMapping("/{symbol}")
    public Map<String,Object> remove(@RequestAttribute(HttpBoundary.ACTOR) Actor actor, @PathVariable String symbol,
                                     @RequestBody(required=false) Map<String,Object> body, HttpServletRequest request) {
        if (body != null) Inputs.only(body);
        return ok(favorites.select(actor, symbol, false), request);
    }

    /** 创建或重试上传本人选择的单张图片，原图及重编码后均需在 2 MiB 以内。 */
    @PutMapping("/images/{id}")
    public Map<String,Object> upload(@RequestAttribute(HttpBoundary.ACTOR) Actor actor, @PathVariable String id,
                                     @RequestBody Map<String,Object> body, HttpServletRequest request) {
        return ok(favorites.saveImage(actor, Inputs.uuid(id), body), request);
    }

    /** 本人读取私有图片二进制，禁止共享缓存；资源不存在或属于他人均返回 404。 */
    @GetMapping("/images/{id}")
    public ResponseEntity<byte[]> image(@RequestAttribute(HttpBoundary.ACTOR) Actor actor, @PathVariable String id) {
        var image = favorites.image(actor, Inputs.uuid(id));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.mediaType()))
                .cacheControl(CacheControl.noStore()).body(image.bytes());
    }

    /** 仅从本人的图片收藏夹移除，不影响已公开、待审的内容或其他账号。 */
    @DeleteMapping("/images/{id}")
    public Map<String,Object> delete(@RequestAttribute(HttpBoundary.ACTOR) Actor actor, @PathVariable String id,
                                     @RequestBody(required=false) Map<String,Object> body, HttpServletRequest request) {
        if (body != null) Inputs.only(body);
        return ok(favorites.removeImage(actor, Inputs.uuid(id)), request);
    }

    /** 集合读取和幂等写入都使用统一响应信封。 */
    private static Map<String,Object> ok(Object data, HttpServletRequest request) {
        return ApiController.envelope("OK", "操作成功", data, ApiController.requestId(request));
    }
}
