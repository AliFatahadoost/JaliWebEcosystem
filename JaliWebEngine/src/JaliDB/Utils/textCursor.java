package JaliDB.Utils;

public class textCursor {
    
    private String text;
    private String afterCursorText;
    
    public textCursor(String text)
    {
        this.text = text
            .replace(",", " , ")
            .replace("(", " ( ")
            .replace(")", " ) ")
            .replace("{", " { ")
            .replace("}", " } ")
            .replace("[", " [ ")
            .replace("]", " ] ")
            .replace("@", " @ ")
            .replace("#", " # ")
            .replace(":", " : ")
            .replace("=", " = ")
            .replace("= =", " == ")
            .replace(">", " > ")
            .replace("<", " < ")
            .replace("=  <", " =< ")
            .replace("=  >", " => ")
            .replace(";", " ; ");
        this.afterCursorText = this.text.replaceAll("\\s+", " ").trim();
    }
    
    
    public String getNextWord() //shows the word and then goes to the next word
    {
        String nextWord = "";
        
        if(afterCursorText.indexOf(" ") != -1){
            nextWord = afterCursorText.substring(0, afterCursorText.indexOf(" "));
            this.afterCursorText = afterCursorText.substring(afterCursorText.indexOf(" ") + 1);
        }
        else
        {
            nextWord = afterCursorText.substring(0);
            this.afterCursorText = "";
        }   
        
        return nextWord;
    }
    
    
    public String showNextWord() //shows next word without going to it
    {
        String nextWord = "";       
        if(afterCursorText.indexOf(" ") != -1){
            nextWord = afterCursorText.substring(0, afterCursorText.indexOf(" "));            
        }
        else
        {
            nextWord = afterCursorText.substring(0);
        }   
        return nextWord;
    }
    
    
    public static boolean isInt(String txt)
    {
        try{Integer.parseInt(txt); return true;}
        catch(NumberFormatException e){return false;}
    }
    
}
