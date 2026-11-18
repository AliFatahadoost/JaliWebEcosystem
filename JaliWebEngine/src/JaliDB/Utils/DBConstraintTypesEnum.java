package JaliDB.Utils;

public enum DBConstraintTypesEnum {
    
    NotNull("NOT NULL"), Unique("UNIQUE"), PrimaryKey("PRIMARY KEY"), AutoIncrement("AUTO INCREMENT"), Check("CHECK");
    
    String syntax;
    
    DBConstraintTypesEnum(String syntax)
    {
        this.syntax = syntax;
    }
    
    public static DBConstraintTypesEnum getTypeByName(String constraintSyntax)
    {
        for(DBConstraintTypesEnum type : DBConstraintTypesEnum.values())
        {
            if(type.syntax.toLowerCase().equals(constraintSyntax))
            {
            
                return type;
            
            }
        }
        
        return null;
    }
    
}
