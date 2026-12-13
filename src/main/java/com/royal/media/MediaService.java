package com.royal.media;

import com.royal.common.Errors;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.royal.tenant.TenantContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Photos. Every file sits in its company's folder and is shown only through a row in media_files, so a name
 * from another company never resolves. The type of file is decided from its first bytes, not from what the
 * caller says it is.
 */
@Service
public class MediaService {
    public enum Owner { ROOM_TYPE, CATALOG_ITEM, HOTEL, HOTEL_LOGO }

    public record Image(long id, String url) {}

    public record Stored(Path file, String contentType) {}

    public static final long MAX_BYTES = 5L * 1024 * 1024;

    private final JdbcClient jdbc;
    private final Path root;

    public MediaService(JdbcClient jdbc, @Value("${royal.media.dir:./data/media}") String dir) {
        this.jdbc = jdbc;
        this.root = Path.of(dir).toAbsolutePath().normalize();
    }

    public static String url(long organizationId, String fileName) {
        return "/api/media/" + organizationId + "/" + fileName;
    }

    public List<Image> list(Owner owner, long ownerId) {
        return listAll(owner).getOrDefault(ownerId, List.of());
    }

    /** Every image of one kind of owner in the current company, by owner id, in display order. */
    public Map<Long, List<Image>> listAll(Owner owner) {
        long org = TenantContext.id();
        Map<Long, List<Image>> result = new HashMap<>();
        jdbc.sql("SELECT id, owner_id, file_name FROM media_files WHERE organization_id = ? AND owner_type = ? "
                        + "ORDER BY sort_order, id")
                .params(org, owner.name())
                .query((rs, i) -> {
                    result.computeIfAbsent(rs.getLong(2), k -> new ArrayList<>())
                            .add(new Image(rs.getLong(1), url(org, rs.getString(3))));
                    return null;
                }).list();
        return result;
    }

    /** Adds a photo; when the owner already has [max], the newest is refused (max 1 replaces instead). */
    public Image add(Owner owner, long ownerId, MultipartFile upload, int max) {
        long org = TenantContext.id();
        byte[] bytes = read(upload);
        String[] type = sniff(bytes);
        long existing = jdbc.sql("SELECT COUNT(*) FROM media_files WHERE organization_id = ? AND owner_type = ? AND owner_id = ?")
                .params(org, owner.name(), ownerId).query(Long.class).single();
        if (max == 1) {
            removeAll(owner, ownerId);
            existing = 0;
        } else if (existing >= max) {
            throw Errors.conflict("IMAGE_LIMIT", "At most " + max + " photos");
        }
        String name = UUID.randomUUID().toString().replace("-", "") + "." + type[1];
        try {
            Path dir = root.resolve(Long.toString(org));
            Files.createDirectories(dir);
            Files.write(dir.resolve(name), bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        var keys = new GeneratedKeyHolder();
        try {
            jdbc.sql("INSERT INTO media_files (organization_id, owner_type, owner_id, file_name, content_type, size_bytes, sort_order) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?)")
                    .params(org, owner.name(), ownerId, name, type[0], bytes.length, (int) existing).update(keys);
        } catch (RuntimeException e) {
            deleteFile(org, name);
            throw e;
        }
        return new Image(keys.getKey().longValue(), url(org, name));
    }

    public void delete(Owner owner, long ownerId, long imageId) {
        long org = TenantContext.id();
        var name = jdbc.sql("SELECT file_name FROM media_files WHERE id = ? AND organization_id = ? AND owner_type = ? AND owner_id = ?")
                .params(imageId, org, owner.name(), ownerId).query(String.class).optional().orElseThrow(Errors::notFound);
        jdbc.sql("DELETE FROM media_files WHERE id = ? AND organization_id = ?").params(imageId, org).update();
        deleteFile(org, name);
        var rest = list(owner, ownerId);
        for (int i = 0; i < rest.size(); i++) setOrder(rest.get(i).id(), i);
    }

    public void removeAll(Owner owner, long ownerId) {
        long org = TenantContext.id();
        for (String name : jdbc.sql("SELECT file_name FROM media_files WHERE organization_id = ? AND owner_type = ? AND owner_id = ?")
                .params(org, owner.name(), ownerId).query(String.class).list()) {
            deleteFile(org, name);
        }
        jdbc.sql("DELETE FROM media_files WHERE organization_id = ? AND owner_type = ? AND owner_id = ?")
                .params(org, owner.name(), ownerId).update();
    }

    /** The first id becomes the cover. The list must be exactly the owner's current photos. */
    public List<Image> reorder(Owner owner, long ownerId, List<Long> ids) {
        var current = list(owner, ownerId);
        if (ids.size() != current.size() || !current.stream().map(Image::id).collect(java.util.stream.Collectors.toSet())
                .equals(new java.util.HashSet<>(ids))) {
            throw Errors.badRequest("INVALID_ORDER", "List every photo of this item exactly once");
        }
        for (int i = 0; i < ids.size(); i++) setOrder(ids.get(i), i);
        return list(owner, ownerId);
    }

    /** Resolves a public URL; empty unless the company really has this file. */
    public java.util.Optional<Stored> find(long organizationId, String fileName) {
        return jdbc.sql("SELECT content_type FROM media_files WHERE organization_id = ? AND file_name = ?")
                .params(organizationId, fileName).query(String.class).optional()
                .map(type -> new Stored(root.resolve(Long.toString(organizationId)).resolve(fileName), type))
                .filter(s -> Files.isRegularFile(s.file()));
    }

    private void setOrder(long id, int order) {
        jdbc.sql("UPDATE media_files SET sort_order = ? WHERE id = ? AND organization_id = ?")
                .params(order, id, TenantContext.id()).update();
    }

    private void deleteFile(long org, String name) {
        try {
            Files.deleteIfExists(root.resolve(Long.toString(org)).resolve(name));
        } catch (IOException ignored) {
            // The row is gone, so the file can no longer be reached.
        }
    }

    private static byte[] read(MultipartFile upload) {
        if (upload == null || upload.isEmpty()) throw Errors.badRequest("EMPTY_FILE", "Choose a photo");
        if (upload.getSize() > MAX_BYTES) throw Errors.badRequest("FILE_TOO_LARGE", "A photo can be at most 5 MB");
        try {
            return upload.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** {content type, extension} from the file's magic bytes: JPEG, PNG or WebP only. */
    static String[] sniff(byte[] b) {
        if (b.length > 12 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return new String[] {"image/jpeg", "jpg"};
        }
        if (b.length > 12 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return new String[] {"image/png", "png"};
        }
        if (b.length > 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return new String[] {"image/webp", "webp"};
        }
        throw Errors.badRequest("UNSUPPORTED_IMAGE", "Use a JPG, PNG or WebP photo");
    }
}
