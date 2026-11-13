package jaliwebengine.JaliDB.JaliDB.DataBaseInstructions;
public enum PropertiesTypes {
    notNull("not null"), unique("unique"), autoIncrement("auto increment"), primaryKey("primary key"), check("check(");
    
    private String name;
    
    PropertiesTypes(String name)
    {
        this.name = name;
    }
    
    public boolean doesItHaveMe(String properties)
    {
        if(properties.toLowerCase().contains(name.toLowerCase()))
            return true;
        
        return false;
    }
    
    public String getName()
    {
        return this.name;
    }
}
