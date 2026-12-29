package ch.so.agi.solex.rrb;

import ch.interlis.ili2c.config.Configuration;
import ch.interlis.ili2c.config.FileEntry;
import ch.interlis.ili2c.config.FileEntryKind;
import ch.interlis.ili2c.metamodel.TransferDescription;
import ch.interlis.iom.IomObject;
import ch.interlis.iom_j.xtf.XtfStartTransferEvent;
import ch.interlis.iom_j.xtf.XtfWriter;
import ch.interlis.iox.IoxException;
import ch.interlis.iox_j.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static ch.so.agi.solex.rrb.RrbMapping.MODEL;

final class RrbTransfer {
    private final TransferDescription model;

    RrbTransfer(Path directory) throws IOException {
        var cfg = new Configuration();
        cfg.setAutoCompleteModelList(false);
        for (String name : List.of("ObjectPool_V1_0", MODEL)) {
            var file = directory.resolve(name + ".ili").toAbsolutePath();
            cfg.addFileEntry(new FileEntry(file.toString(), FileEntryKind.ILIMODELFILE));
        }
        model = ch.interlis.ili2c.Main.runCompiler(cfg);
        if (model == null || !MODEL.equals(model.getLastModel().getName()))
            throw new IOException("Cannot compile " + MODEL + " in " + directory);
    }

    void write(Path output, String dataset, RrbMapping data) throws IOException {
        try {
            var writer = new XtfWriter(output.resolve(dataset + ".xtf").toFile(), model);
            try {
                writer.write(new XtfStartTransferEvent("SO-LEX RRB"));
                basket(writer, dataset, "Core", data.core);
                basket(writer, dataset, "Decisions", data.decisions);
                basket(writer, dataset, "Structure", data.structure);
                basket(writer, dataset, "Citations", data.citations);
                writer.write(new EndTransferEvent());
            } finally {
                writer.close();
            }
        } catch (IoxException e) {
            throw new IOException("Cannot write " + dataset, e);
        }
    }

    private static void basket(XtfWriter writer, String dataset, String topic, List<IomObject> objects)
            throws IoxException {
        var id = RrbIds.uuid("basket/" + dataset + "/" + topic);
        writer.write(new StartBasketEvent(MODEL + "." + topic, id));
        for (var object : objects) writer.write(new ObjectEvent(object));
        writer.write(new EndBasketEvent());
    }
}
