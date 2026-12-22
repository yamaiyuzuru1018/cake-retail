package demo;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@SpringBootApplication @RestController @RequestMapping("/api")
public class CakeApplication {
 private static final int ITERATIONS=120000;
 private static final Map<String,List<String>> FIELDS=Map.of(
  "cake_categories",List.of("name","description"),
  "cakes",List.of("category_id","name","price","stock","description","status"),
  "addresses",List.of("user_id","receiver","phone","address","is_default")
 );
 private final JdbcTemplate db;private final SecureRandom random=new SecureRandom();
 public CakeApplication(JdbcTemplate db){this.db=db;}
 public static void main(String[] args){SpringApplication.run(CakeApplication.class,args);}
 @GetMapping("/users") List<Map<String,Object>> users(){return db.queryForList("SELECT id,username,phone,status,created_at FROM users ORDER BY id DESC");}
 @PostMapping("/auth/register") @ResponseStatus(HttpStatus.CREATED) void register(@RequestBody Map<String,Object> input){String username=text(input.get("username"),80),phone=text(input.get("phone"),40);String password=String.valueOf(input.get("password"));if(username.length()<2||!password.matches(".{8,100}"))throw error(HttpStatus.BAD_REQUEST,"用户名至少 2 个字符，密码长度须为 8 到 100 位");db.update("INSERT INTO users(username,password_hash,phone) VALUES(?,?,?)",username,hash(password.toCharArray()),phone);}
 @PostMapping("/auth/login") Map<String,Object> login(@RequestBody Map<String,Object> input){String username=String.valueOf(input.get("username")),password=String.valueOf(input.get("password"));List<Map<String,Object>> rows=db.queryForList("SELECT id,password_hash,status FROM users WHERE username=?",username);if(rows.isEmpty()||!"active".equals(rows.get(0).get("status"))||!verify(password,rows.get(0).get("password_hash").toString()))throw error(HttpStatus.UNAUTHORIZED,"用户名或密码无效，或账号已停用");return Map.of("id",rows.get(0).get("id"),"username",username,"message","登录成功（教学演示）");}
 @GetMapping("/{module}") List<Map<String,Object>> list(@PathVariable String module){if(module.equals("orders"))return db.queryForList("SELECT * FROM orders ORDER BY id DESC");fields(module);return db.queryForList("SELECT * FROM "+module+" ORDER BY id DESC");}
 @PutMapping("/users/{id}/status") void userStatus(@PathVariable long id,@RequestBody Map<String,String> input){String s=input.get("status");if(!List.of("active","disabled").contains(s))throw error(HttpStatus.BAD_REQUEST,"用户状态无效");if(db.update("UPDATE users SET status=? WHERE id=?",s,id)==0)throw error(HttpStatus.NOT_FOUND,"用户不存在");}
 @PostMapping("/{module}") @ResponseStatus(HttpStatus.CREATED) @Transactional void create(@PathVariable String module,@RequestBody Map<String,Object> input){if(module.equals("orders")){placeOrder(input);return;}List<String> cols=fields(module);List<Object> vals=new ArrayList<>();for(String c:cols)vals.add(validate(c,input.get(c)));verify(cols,vals);String marks=String.join(",",Collections.nCopies(cols.size(),"?"));db.update("INSERT INTO "+module+" ("+String.join(",",cols)+") VALUES ("+marks+")",vals.toArray());}
 private void placeOrder(Map<String,Object> input){long uid=identifier(input.get("user_id")),cid=identifier(input.get("cake_id")),aid=identifier(input.get("address_id"));int quantity=integer(input.get("quantity"),1,1000);if(db.queryForList("SELECT id FROM users WHERE id=? AND status='active'",uid).isEmpty())throw error(HttpStatus.BAD_REQUEST,"有效用户不存在");if(db.queryForList("SELECT id FROM addresses WHERE id=? AND user_id=?",aid,uid).isEmpty())throw error(HttpStatus.BAD_REQUEST,"收货地址不属于该用户");Map<String,Object> cake;try{cake=db.queryForMap("SELECT price,stock,status FROM cakes WHERE id=?",cid);}catch(Exception e){throw error(HttpStatus.BAD_REQUEST,"蛋糕不存在");}if(!"active".equals(cake.get("status")))throw error(HttpStatus.CONFLICT,"商品暂不可售");int changed=db.update("UPDATE cakes SET stock=stock-? WHERE id=? AND stock>=?",quantity,cid,quantity);if(changed==0)throw error(HttpStatus.CONFLICT,"库存不足");BigDecimal total=((BigDecimal)cake.get("price")).multiply(BigDecimal.valueOf(quantity));db.update("INSERT INTO orders(user_id,cake_id,address_id,quantity,total_amount) VALUES(?,?,?,?,?)",uid,cid,aid,quantity,total);}
 @PutMapping("/{module}/{id}") void edit(@PathVariable String module,@PathVariable long id,@RequestBody Map<String,Object> input){List<String> cols=fields(module);List<Object> vals=new ArrayList<>();for(String c:cols)vals.add(validate(c,input.get(c)));verify(cols,vals);vals.add(id);String set=String.join(",",cols.stream().map(c->c+"=?").toList());if(db.update("UPDATE "+module+" SET "+set+" WHERE id=?",vals.toArray())==0)throw error(HttpStatus.NOT_FOUND,"记录不存在");}
 @DeleteMapping("/{module}/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) void delete(@PathVariable String module,@PathVariable long id){fields(module);if(db.update("DELETE FROM "+module+" WHERE id=?",id)==0)throw error(HttpStatus.NOT_FOUND,"记录不存在");}
 private void verify(List<String> cols,List<Object> vals){for(int i=0;i<cols.size();i++){String c=cols.get(i),table=c.equals("category_id")?"cake_categories":c.equals("user_id")?"users":null;if(table!=null&&db.queryForList("SELECT id FROM "+table+" WHERE id=?",vals.get(i)).isEmpty())throw error(HttpStatus.BAD_REQUEST,"关联记录不存在");}}
 private List<String> fields(String m){List<String> f=FIELDS.get(m);if(f==null)throw error(HttpStatus.NOT_FOUND,"模块不存在");return f;}
 private Object validate(String c,Object v){if(c.endsWith("_id"))return identifier(v);if(c.equals("stock"))return integer(v,0,100000);if(c.equals("price")){try{BigDecimal d=new BigDecimal(String.valueOf(v));if(d.signum()>=0&&d.scale()<=2)return d;}catch(NumberFormatException ignored){}throw error(HttpStatus.BAD_REQUEST,"价格须为非负数且最多两位小数");}if(c.equals("is_default")){if(v instanceof Boolean b)return b;throw error(HttpStatus.BAD_REQUEST,"默认地址标记无效");}if(c.equals("status")&&!List.of("active","soldout").contains(v))throw error(HttpStatus.BAD_REQUEST,"商品状态无效");int max=switch(c){case "description"->1500;case "address"->250;case "name"->150;default->100;};return text(v,max);}
 private int integer(Object v,int min,int max){try{int n=Integer.parseInt(String.valueOf(v));if(n>=min&&n<=max)return n;}catch(NumberFormatException ignored){}throw error(HttpStatus.BAD_REQUEST,"请输入有效数量");}
 private long identifier(Object v){try{long n=Long.parseLong(String.valueOf(v));if(n>0)return n;}catch(NumberFormatException ignored){}throw error(HttpStatus.BAD_REQUEST,"请选择有效关联记录");}
 private String text(Object v,int max){if(v instanceof String s&&!s.isBlank()&&s.strip().length()<=max)return s.strip();throw error(HttpStatus.BAD_REQUEST,"必填文本为空或长度超限");}
 private String hash(char[] password){try{byte[] salt=new byte[16];random.nextBytes(salt);PBEKeySpec spec=new PBEKeySpec(password,salt,ITERATIONS,256);byte[] derived=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();spec.clearPassword();return "pbkdf2$"+ITERATIONS+"$"+Base64.getEncoder().encodeToString(salt)+"$"+Base64.getEncoder().encodeToString(derived);}catch(Exception e){throw new IllegalStateException("密码处理失败",e);}}
 private boolean verify(String password,String stored){try{String[] p=stored.split("\\$");if(p.length!=4||!p[0].equals("pbkdf2"))return false;byte[] salt=Base64.getDecoder().decode(p[2]),expected=Base64.getDecoder().decode(p[3]);PBEKeySpec spec=new PBEKeySpec(password.toCharArray(),salt,Integer.parseInt(p[1]),expected.length*8);byte[] actual=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();spec.clearPassword();return MessageDigest.isEqual(expected,actual);}catch(Exception e){return false;}}
 private ResponseStatusException error(HttpStatus s,String m){return new ResponseStatusException(s,m);}
 @ExceptionHandler(ResponseStatusException.class) ResponseEntity<Map<String,String>> problem(ResponseStatusException e){return ResponseEntity.status(e.getStatus()).body(Map.of("error",e.getReason()));}
 @ExceptionHandler(DataIntegrityViolationException.class) @ResponseStatus(HttpStatus.CONFLICT) Map<String,String> conflict(){return Map.of("error","账号重复、关联记录不存在或数据库约束不满足");}
}
