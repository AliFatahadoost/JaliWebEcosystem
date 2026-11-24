package jaliwebengine.JaliDB.Templates;

import jaliwebengine.JaliUtils.*;
import java.util.ArrayList;

public class ConstraintsTemplates {
    
    String tableName;
    ArrayList<ColumnTemplates> columnNames;//usually there is only one but for unique there could be multiple
    ConstraintsEnum constraint;
    
    private enum ConstraintsEnum{
        NotNull("not null"), AutoIncrement("identity"), Unique("unique"), PrimaryKey("primary key"), Related("related");
        private final String syntaxName;
        ConstraintsEnum(String syntaxName)
        {
            this.syntaxName = syntaxName;
        }
    }
    
    
    String relatedToTable;//this one is for Related Constraint
    
    //these are for the Auto Incrementing constraints
    int startingIndex;
    int countIndexBy;
    
    
}
