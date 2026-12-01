package integration;

import java.math.BigDecimal;
import legstar.samples.rdef03.Rdef03Record;
import legstar.samples.rdef06.Rdef06Record;
import legstar.samples.rdef07.Rdef07Record;
import org.legstar.cobol.model.Copybook;

public class GeneratedRecords {
    public static Copybook shortPackedBranch() {
        var record = new Rdef03Record();
        record.setComSelect((short) 1);
        var choice = new Rdef03Record.ComDetail1Choice();
        var group = new Rdef03Record.ComDetail1Choice.ComDetail2();
        group.setComAmount(new BigDecimal("235.38"));
        choice.setComDetail2(group);
        record.setComDetail1Choice(choice);
        return record;
    }

    public static Copybook emptyChoiceWithGroupFirst() {
        var record = new Rdef03Record();
        record.setComDetail1Choice(new Rdef03Record.ComDetail1Choice());
        return record;
    }

    public static Copybook occursBranch() {
        var record = new Rdef06Record();
        record.setOptlStructInd(BigDecimal.ONE);
        var choice = new Rdef06Record.OptlItemChoice();
        var row = new Rdef06Record.OptlItemChoice.OptlStruct();
        row.setOptlStructField1("A");
        row.setOptlStructField2("B");
        choice.setOptlStruct(new Rdef06Record.OptlItemChoice.OptlStruct[]{row});
        record.setOptlItemChoice(choice);
        return record;
    }

    public static Copybook ambiguousSecondOccurrence() {
        var record = new Rdef07Record();
        record.setComCounter(BigDecimal.valueOf(2));
        var second = new Rdef07Record.ComStruct();
        var choice = new Rdef07Record.ComStruct.ComAlt1Choice();
        choice.setComAlt1(BigDecimal.ONE);
        choice.setComAlt2("AB");
        second.setComAlt1Choice(choice);
        record.setComStruct(new Rdef07Record.ComStruct[]{new Rdef07Record.ComStruct(), second});
        return record;
    }
}
