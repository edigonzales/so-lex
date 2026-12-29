package ch.so.agi.solex.bgs;

import ch.interlis.ili2c.config.*;
import ch.interlis.ili2c.metamodel.TransferDescription;
import ch.interlis.iom.IomObject;
import ch.interlis.iom_j.Iom_jObject;
import ch.interlis.iom_j.xtf.*;
import ch.interlis.iox_j.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

final class Transfer {
    static final String MODEL = "SO_AGI_Legal_20261222";
    static final String CORE = "Core.", LAW = "Legislation.", STRUCT = "Structure.";
    final List<Row> rows = new ArrayList<>();

    static void require(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }

    static String uuid(String key) {
        return UUID.nameUUIDFromBytes(("so-lex/bgs/" + key).getBytes(StandardCharsets.UTF_8)).toString();
    }

    record Row(String tag, String id, Map<String,String> fields, Map<String,String> refs) {
        Row field(String name, Object value) {
            if (value != null && !value.toString().isBlank()) fields.put(name, value.toString());
            return this;
        }
        Row ref(String name, Row row) {
            if (row != null) refs.put(name, Objects.requireNonNull(row.id));
            return this;
        }
        String get(String name) { return fields.get(name); }
        String link(String name) { return refs.get(name); }

        IomObject iom() {
            var obj = new Iom_jObject(MODEL + "." + tag, id);
            fields.forEach(obj::setattrvalue);
            refs.forEach((name,target) -> {
                var ref = new Iom_jObject("REF",null);
                ref.setobjectrefoid(target);
                obj.addattrobj(name,ref);
            });
            return obj;
        }

    }

    Row add(String tag,String key) {
        var row = new Row(tag,key==null ? null : uuid(tag+"/"+key),new TreeMap<>(),new TreeMap<>());
        rows.add(row);
        return row;
    }

    static TransferDescription compile(Path directory) {
        var file = directory.resolve(MODEL + ".ili");
        var cfg = new Configuration();
        cfg.setAutoCompleteModelList(false);
        cfg.addFileEntry(new FileEntry(directory.resolve("ObjectPool_V1_0.ili").toAbsolutePath().toString(),FileEntryKind.ILIMODELFILE));
        cfg.addFileEntry(new FileEntry(file.toAbsolutePath().toString(),FileEntryKind.ILIMODELFILE));
        var td = Objects.requireNonNull(ch.interlis.ili2c.Main.runCompiler(cfg),"Compilation failed");
        if (!MODEL.equals(td.getLastModel().getName()) || !"2026-12-22".equals(td.getLastModel().getModelVersion()))
            throw new IllegalStateException("Unexpected model identity");
        return td;
    }

    void write(Path file, TransferDescription td) throws Exception {
        Files.createDirectories(file.toAbsolutePath().getParent());
        var out = new XtfWriter(file.toFile(),td);
        try {
            out.write(new XtfStartTransferEvent("SO-LEX BGS"));
            for (String topic:List.of("Core","Legislation","Structure")) {
                out.write(new StartBasketEvent(MODEL+"."+topic,uuid("basket/"+file.getFileName()+"/"+topic)));
                for (Row row:rows) if (row.tag.startsWith(topic+".")) out.write(new ObjectEvent(row.iom()));
                out.write(new EndBasketEvent());
            }
            out.write(new EndTransferEvent());
        } finally { out.close(); }
    }
}
