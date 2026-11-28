package jaliwebengine.JaliDB.Templates;

import jaliwebengine.JaliUtils.*;
import java.util.ArrayList;
import java.util.HashMap;

public class ConstraintsTemplates {
    
    public HashMap<String, ColumnTemplates> columnNames;//usually there is only one but for unique there could be multiple
    public ConstraintsEnum constraint;
    
    public enum ConstraintsEnum{
        NotNull("not null"), AutoIncrement("identity"), Unique("unique"), PrimaryKey("primary key"), Related("related");
        private final String syntaxName;
        ConstraintsEnum(String syntaxName)
        {
            this.syntaxName = syntaxName;
        }
        
        public String getName()
        {
            return this.syntaxName;
        }
        
        private static ConstraintsEnum getConstraintByName(String name) throws Exception
        {
            for(ConstraintsEnum v : ConstraintsEnum.values())
            {
                if(v.syntaxName.equalsIgnoreCase(name))
                    return v;
            }
            throw new Exception("Given constraint was not valid : " + name);
        }
    }
    
    
    @Override
    public String toString()
    {
        String result = "";
        
        
        
        return result;
    }
    
    public ConstraintsTemplates(String constraintName, ColumnTemplates column) throws Exception
    {
        this.constraint = ConstraintsEnum.getConstraintByName(constraintName);
        columnNames.put(column.columnName, column);
    } 
    
    public ConstraintsTemplates(String constraintName, HashMap<String, ColumnTemplates> columns) throws Exception
    {
        this.constraint = ConstraintsEnum.getConstraintByName(constraintName);
        if(!this.constraint.equals(ConstraintsEnum.Unique))
            throw new Exception("given constraint does not support multiple columns : " + this.constraint.syntaxName);
        for(ColumnTemplates c : columns.values())
        {
            columnNames.put(c.columnName, c);
        }
    } 
    
    
    String relatedToTable;//this one is for Related Constraint
    
    //these are for the Auto Incrementing constraints
    int startingIndex;
    int countIndexBy;
    
    
}
