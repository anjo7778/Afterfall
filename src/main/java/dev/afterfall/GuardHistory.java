package dev.afterfall;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Per-world denial evidence. Only SavedData can grant duty. No file IO on a duty query. */
final class GuardHistory {
    private final Map<UUID,String> latest=new HashMap<>();
    private final Set<UUID> broken=new HashSet<>();
    private Path root;
    private boolean unavailable;

    boolean held(UUID member) { return root==null || unavailable || broken.contains(member); }

    UUID revision(UUID member) {
        var row=latest.get(member);
        return row==null ? null : UUID.fromString(row.substring(0,36));
    }

    private static String stamp(ResidentGuardDuty.Grant g,boolean revoked) {
        String base=g.id()+" "+g.member()+" "+g.home()+" "+g.founder()+" "+g.role()+" "+(revoked ? "closed":"open");
        return g.bell()==null ? base : base+" "+g.bell().pos().asLong()+" "+g.bell().identity();
    }

    boolean confirms(ResidentGuardDuty.Grant g) {
        return !held(g.member()) && stamp(g,false).equals(latest.get(g.member()));
    }

    boolean superseded(ResidentGuardDuty.Grant g) {
        return !held(g.member()) && latest.containsKey(g.member())
                && (!g.id().equals(revision(g.member())) || stamp(g,true).equals(latest.get(g.member())));
    }

    void attach(Path directory) {
        if(root!=null) return;
        root=directory.resolve("guard_history");
        if(Files.notExists(root)) return;
        try(var files=Files.newDirectoryStream(root,"*.state")) {
            for(Path file:files) {
                String name=file.getFileName().toString();
                UUID member;
                try { member=UUID.fromString(name.substring(0,name.length()-6)); }
                catch(IllegalArgumentException malformed) { continue; }
                try {
                    if(!name.equals(member+".state") || Files.size(file)>256) throw new IOException();
                    String row=Files.readString(file);
                    String[] v=row.split(" ");
                    if(v.length!=6 && v.length!=8) throw new IOException();
                    var bell=v.length==6 ? null : new ResidentGuardDuty.Bell(
                            net.minecraft.core.BlockPos.of(Long.parseLong(v[6])),UUID.fromString(v[7]));
                    var g=new ResidentGuardDuty.Grant(UUID.fromString(v[0]),UUID.fromString(v[2]),
                            UUID.fromString(v[3]),member,SettlementRoster.Role.valueOf(v[4]),bell);
                    if(!stamp(g,v[5].equals("closed")).equals(row) || !Files.isRegularFile(root.resolve(g.id()+".issued")))
                        throw new IOException();
                    latest.put(member,row);
                } catch(IOException | RuntimeException bad) { broken.add(member); }
            }
        } catch(IOException | RuntimeException error) { unavailable=true; }
    }

    // Reserve even failed IDs. Publish the new revision before acknowledging the command.
    boolean publish(ResidentGuardDuty.Grant g,boolean revoke) {
        UUID member=g.member();
        if(held(member) || (revoke && latest.containsKey(member) && !confirms(g))) return false;
        try {
            Files.createDirectories(root);
            var issued=root.resolve(g.id()+".issued");
            if(!revoke || !latest.containsKey(member)) Files.createFile(issued);
            String row=stamp(g,revoke);
            var draft=Files.createTempFile(root,"duty-", ".tmp");
            var bytes=ByteBuffer.wrap(row.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            try(var out=FileChannel.open(draft,StandardOpenOption.WRITE)) {
                while(bytes.hasRemaining()) out.write(bytes);
                out.force(true);
            }
            Files.move(draft,root.resolve(member+".state"),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            latest.put(member,row);
            return true;
        } catch(IOException | RuntimeException failure) {
            broken.add(member);
            com.mojang.logging.LogUtils.getLogger().error("Guard history unavailable for {}",member,failure);
            return false;
        }
    }
}
