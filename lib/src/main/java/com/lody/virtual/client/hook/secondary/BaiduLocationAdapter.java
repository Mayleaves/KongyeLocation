package com.lody.virtual.client.hook.secondary;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Address;
import android.location.Geocoder;
import android.os.*;
import android.text.TextUtils;
import android.util.Log;
import com.lody.virtual.client.hook.base.MethodProxy;
import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.client.ipc.VirtualLocationManager;
import com.lody.virtual.remote.vloc.VLocation;
import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/** Adapts only the embedded Baidu LocationClient's typed location delivery. */
public final class BaiduLocationAdapter {
    private static final String TAG = "KongyeBaiduLocation";
    private static final ExecutorService resolver = Executors.newSingleThreadExecutor();
    private static final Map<String, Future<Address>> addresses = new ConcurrentHashMap<>();
    private final Map<String,String> cityCodes = new HashMap<>();
    private static org.json.JSONObject administrativeCodes;
    private final Context context;
    private String requestedCoordinateType;

    private BaiduLocationAdapter(Context context) {
        this.context = context;
    }

    /** Some apps own LocationClient directly in an Activity rather than a bound Service. */
    public static void repairActivityLocationClients(android.app.Activity activity) {
        if (VirtualLocationManager.get().getMode() == VirtualLocationManager.MODE_CLOSE) return;
        java.lang.ref.WeakReference<android.app.Activity> reference = new java.lang.ref.WeakReference<>(activity);
        Handler main = new Handler(Looper.getMainLooper());
        main.post(new Runnable() {
            int remaining = 20;
            @Override public void run() {
                android.app.Activity owner = reference.get();
                if (owner == null || owner.isDestroyed() || owner.isFinishing()) return;
                if (!new BaiduLocationAdapter(owner.getApplicationContext()).attachOwnedClients(owner, false) && --remaining > 0) main.postDelayed(this, 100);
            }
        });
    }

    /** Also used by isolated SDK regression checks, with a listener that never invokes app actions. */
    public static void repairLocationClient(Context context, Object client) {
        if (client == null || VirtualLocationManager.get().getMode() == VirtualLocationManager.MODE_CLOSE) return;
        try { new BaiduLocationAdapter(context).attachClient(client, false); }
        catch (ReflectiveOperationException | RuntimeException error) { Log.w(TAG, "Unable to attach location client", error); }
    }

    static void repairLocalLocationClient(Context context, IBinder binder) {
        if (!(binder instanceof Binder)) return;
        try {
            for (Class<?> type=binder.getClass();type!=null && type!=Binder.class;type=type.getSuperclass()) {
                for(Field field:type.getDeclaredFields()) {
                    if(!android.app.Service.class.isAssignableFrom(field.getType()))continue;
                    field.setAccessible(true);
                    Object owner=field.get(binder);
                    if(owner==null)continue;
                    BaiduLocationAdapter adapter=new BaiduLocationAdapter(context);
                    Handler main=new Handler(Looper.getMainLooper());
                    main.post(new Runnable() {
                        int remaining=20;
                        @Override public void run() {
                            if(!adapter.attachOwnedClients(owner, true) && --remaining>0)main.postDelayed(this,100);
                        }
                    });
                }
            }
        }catch(ReflectiveOperationException | RuntimeException error) {
            Log.w(TAG,"Unable to inspect owned location service",error);
        }
    }

    private boolean attachOwnedClients(Object service, boolean refreshCache) {
        try {
            for(Class<?> type=service.getClass();type!=null && !type.getName().startsWith("android.");type=type.getSuperclass()) {
                for(Field field:type.getDeclaredFields()) {
                    if(!"com.baidu.location.LocationClient".equals(field.getType().getName()))continue;
                    field.setAccessible(true);Object client=field.get(service);
                    if(client==null)return false;
                    attachClient(client, refreshCache);
                }
            }
            return true;
        }catch(ReflectiveOperationException | RuntimeException error) {
            Log.w(TAG,"Unable to attach owned location client",error);return true;
        }
    }

    private void attachClient(Object client, boolean refreshCache) throws ReflectiveOperationException {
        if (!"com.baidu.location.LocationClient".equals(client.getClass().getName())) return;
        Object option=client.getClass().getMethod("getLocOption").invoke(client);
        requestedCoordinateType=(String)option.getClass().getMethod("getCoorType").invoke(option);
        for(Field clientField:client.getClass().getDeclaredFields()) {
            if(!Handler.class.isAssignableFrom(clientField.getType()))continue;
            clientField.setAccessible(true); Handler handler=(Handler)clientField.get(client);
            if(handler!=null)attachHandler(handler);
        }
        // Activity ownership only adapts future SDK callbacks; it must never start a
        // request or replay cached callbacks into a business action while opening a page.
        if(refreshCache && VirtualLocationManager.get().getMode()!=VirtualLocationManager.MODE_CLOSE) {
            for(Field cached:client.getClass().getDeclaredFields()) {
                if(!"com.baidu.location.BDLocation".equals(cached.getType().getName()))continue;
                cached.setAccessible(true);
                Parcelable old=(Parcelable)cached.get(client);
                Parcelable updated=replace(old);
                if(updated!=old) {
                    cached.set(client,updated);
                    client.getClass().getMethod("onReceiveLocation",cached.getType()).invoke(client,updated);
                    break;
                }
            }
        }
    }

    private void attachHandler(Handler handler) throws ReflectiveOperationException {
        if(!handler.getClass().getName().startsWith("com.baidu.location.LocationClient$"))return;
        Field callback=Handler.class.getDeclaredField("mCallback"); callback.setAccessible(true);
        Handler.Callback previous=(Handler.Callback)callback.get(handler);
        if(previous instanceof LocationDelivery)return;
        callback.set(handler,new LocationDelivery(previous));
        warmAddress();
        Log.i(TAG,"Attached LocationClient delivery");
    }

    private Future<Address> warmAddress() {
        if (VirtualLocationManager.get().getMode()==VirtualLocationManager.MODE_CLOSE) return null;
        VLocation point=VirtualLocationManager.get().getLocation();
        if(point==null)return null;
        String key=point.latitude+","+point.longitude;
        if(addresses.size()>=32 && !addresses.containsKey(key))addresses.clear();
        return addresses.computeIfAbsent(key, ignored -> resolver.submit(() -> {
            try {
                List<Address> result=new Geocoder(context,Locale.SIMPLIFIED_CHINESE)
                        .getFromLocation(point.latitude,point.longitude,1);
                return result==null||result.isEmpty()?null:result.get(0);
            } catch(Exception error) { return null; }
        }));
    }

    private final class LocationDelivery implements Handler.Callback {
        private final Handler.Callback previous;
        LocationDelivery(Handler.Callback previous) {this.previous=previous;}
        @Override public boolean handleMessage(Message message) {
            if (VirtualLocationManager.get().getMode()!=VirtualLocationManager.MODE_CLOSE) {
                try {
                    if(message.what==21) {
                        Bundle bundle=message.getData(); bundle.setClassLoader(context.getClassLoader());
                        Parcelable value=bundle.getParcelable("locStr");
                        Parcelable replacement=replaceWithDiagnostics(value);
                        if(replacement!=value)bundle.putParcelable("locStr",replacement);
                    } else if(message.what==701 && message.obj instanceof Parcelable) {
                        message.obj=replaceWithDiagnostics((Parcelable)message.obj);
                    }
                } catch(ReflectiveOperationException | RuntimeException error) {
                    Log.w(TAG,"Location result left unchanged",error);
                }
            }
            return previous!=null && previous.handleMessage(message);
        }
    }

    private Parcelable replaceWithDiagnostics(Parcelable value) throws ReflectiveOperationException {
        Parcelable result = replace(value);
        if (!"com.kingosoft.activity_kb_common".equals(MethodProxy.getAppPkg())
                || !com.lody.virtual.helper.utils.LocationDiagnosticLog.isEnabled()) return result;
        try {
            if (value == null || !"com.baidu.location.BDLocation".equals(value.getClass().getName())) return result;
            Class<?> type = value.getClass();
            org.json.JSONObject row = new org.json.JSONObject();
            row.put("event", "sdk_delivery");
            row.put("package", MethodProxy.getAppPkg());
            row.put("user", MethodProxy.getAppUserId());
            row.put("originalStatus", type.getMethod("getLocType").invoke(value));
            row.put("deliveredStatus", type.getMethod("getLocType").invoke(result));
            row.put("coordinateType", type.getMethod("getCoorType").invoke(result));
            row.put("adapted", result != value);
            row.put("latitude", type.getMethod("getLatitude").invoke(result));
            row.put("longitude", type.getMethod("getLongitude").invoke(result));
            com.lody.virtual.helper.utils.LocationDiagnosticLog.record(row);
        } catch (Exception ignored) { }
        return result;
    }

    private Parcelable replace(Parcelable value) throws ReflectiveOperationException {
        if(value==null || !value.getClass().getName().equals("com.baidu.location.BDLocation"))return value;
        if (VirtualLocationManager.get().getMode() == VirtualLocationManager.MODE_CLOSE) return value;
        if (context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED
                && context.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return value;
        Class<?> type=value.getClass();
        int status=(Integer)type.getMethod("getLocType").invoke(value);
        String coordinateType=(String)type.getMethod("getCoorType").invoke(value);
        Log.i(TAG,"SDK result status="+status+" coordinateType="+coordinateType);
        if(status!=61 && status!=161 && status!=62)return value;
        VLocation point=VirtualLocationManager.get().getLocation();
        if(point==null)return value;
        if (!Double.isFinite(point.latitude) || !Double.isFinite(point.longitude)
                || Math.abs(point.latitude) > 90 || Math.abs(point.longitude) > 180) return value;
        if(coordinateType==null)coordinateType=requestedCoordinateType;
        double[] converted=coordinates(point.latitude,point.longitude,coordinateType);
        if(converted==null)return value;
        Address address=configuredAddress(point);
        if(address==null || TextUtils.isEmpty(address.getLocality())) {
            Future<Address> pending=warmAddress();
            if(pending!=null)try {
                address=pending.get(800,TimeUnit.MILLISECONDS);
            }catch(InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }catch(ExecutionException | TimeoutException ignored){}
        }
        boolean hasCity = address != null && !TextUtils.isEmpty(address.getLocality());
        String adCode = hasCity ? administrativeCode(address) : null;
        // A failed SDK result has no usable real address to preserve. A configured
        // coordinate is still a valid simulated fix when reverse geocoding is unavailable.
        // Keep the previous behavior for successful city results to avoid mismatching them.
        if ((!hasCity || TextUtils.isEmpty(adCode)) && status != 62) return value;
        if (!hasCity) address = new Address(Locale.SIMPLIFIED_CHINESE);
        Object copy=type.getConstructor(type).newInstance(value);
        // In virtual mode the SDK has no real Wi-Fi/cell input; supply the selected virtual fix.
        if(status==62)type.getMethod("setLocType",int.class).invoke(copy,161);
        type.getMethod("setCoorType",String.class).invoke(copy,coordinateType);
        type.getMethod("setRadius",float.class).invoke(copy,8f);
        type.getMethod("setTime",String.class).invoke(copy,
                new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.US).format(new Date()));
        type.getMethod("setLatitude",double.class).invoke(copy,converted[0]);
        type.getMethod("setLongitude",double.class).invoke(copy,converted[1]);
        ClassLoader loader=type.getClassLoader();
        Class<?> builderType=loader.loadClass("com.baidu.location.Address$Builder");
        Object builder=builderType.getConstructor().newInstance();
        set(builderType,builder,"country",address.getCountryName());
        // Preserve the SDK's country-code convention when both results describe China.
        String countryCode=address.getCountryCode();
        String originalCountry=(String)type.getMethod("getCountry").invoke(value);
        if("CN".equals(countryCode) && originalCountry!=null && originalCountry.contains("中国"))
            countryCode=(String)type.getMethod("getCountryCode").invoke(value);
        if("CN".equals(countryCode))countryCode="0";
        set(builderType,builder,"countryCode",countryCode);
        set(builderType,builder,"province",address.getAdminArea());
        set(builderType,builder,"city",address.getLocality());
        String cityCode=cityCode(address.getLocality());
        set(builderType,builder,"cityCode",cityCode);
        set(builderType,builder,"adcode",adCode);
        set(builderType,builder,"district",address.getSubLocality());
        set(builderType,builder,"street",address.getThoroughfare());
        Object sdkAddress=builderType.getMethod("build").invoke(builder);
        type.getMethod("setAddr",loader.loadClass("com.baidu.location.Address")).invoke(copy,sdkAddress);
        Log.i(TAG,"Delivered SDK location city="+address.getLocality()+" cityCode="+cityCode+" adCode="+adCode+" coordinateType="+coordinateType
                +" messageStatus="+status);
        return (Parcelable)copy;
    }

    private static void set(Class<?> type,Object builder,String method,String text) throws ReflectiveOperationException {
        if(text!=null)type.getMethod(method,String.class).invoke(builder,text);
    }

    private String cityCode(String city) {
        if(cityCodes.isEmpty()) {
            try(java.io.InputStream input=context.getAssets().open("cfg/a/DVDirectory.cfg")) {
                java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
                byte[] buffer=new byte[4096];int count;
                while((count=input.read(buffer))!=-1)bytes.write(buffer,0,count);
                collectCities(new org.json.JSONObject(bytes.toString("GB18030")).getJSONArray("cities"));
            }catch(Exception ignored){}
        }
        return cityCodes.get(city);
    }

    private void collectCities(org.json.JSONArray items) throws org.json.JSONException {
        for(int i=0;i<items.length();i++) {
            org.json.JSONObject item=items.getJSONObject(i);
            if(item.has("n") && item.has("i"))cityCodes.put(item.getString("n"),item.getString("i"));
            org.json.JSONArray children=item.optJSONArray("c");
            if(children!=null)collectCities(children);
        }
    }

    private static synchronized String administrativeCode(Address address) {
        try {
            if(administrativeCodes==null) {
                try(java.io.InputStream input=VirtualCore.get().getContext().getAssets().open("kongye_administrative_codes.json")) {
                    java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();byte[] buffer=new byte[4096];int count;
                    while((count=input.read(buffer))!=-1)bytes.write(buffer,0,count);
                    administrativeCodes=new org.json.JSONObject(bytes.toString("UTF-8"));
                }
            }
            String full=address.getMaxAddressLineIndex()>=0?address.getAddressLine(0):"";
            String province=address.getAdminArea()==null?"":address.getAdminArea();
            String best=null,code=null;
            Iterator<String> keys=administrativeCodes.keys();
            while(keys.hasNext()) {
                String name=keys.next();
                if((full.startsWith(name)||full.startsWith(province+name))&&(best==null||name.length()>best.length())) {
                    best=name;code=administrativeCodes.getString(name);
                }
            }
            return code!=null?code:administrativeCodes.optString(address.getLocality(),null);
        }catch(Exception error){return null;}
    }

    private Address configuredAddress(VLocation point) {
        // A point can change in the host while this guest process is still alive.
        SharedPreferences prefs=VirtualCore.get().getContext().getSharedPreferences(
                "kongye_app_locations",Context.MODE_PRIVATE | Context.MODE_MULTI_PROCESS);
        String prefix="u"+MethodProxy.getAppUserId()+"_"+MethodProxy.getAppPkg()+"_";
        if(prefs.getInt(prefix+"mode",0)==VirtualLocationManager.MODE_USE_GLOBAL)prefix="global_";
        try {
            double configuredLat=Double.parseDouble(prefs.getString(prefix+"lat","NaN"));
            double configuredLon=Double.parseDouble(prefs.getString(prefix+"lon","NaN"));
            if(!Double.isFinite(configuredLat)||!Double.isFinite(configuredLon)
                    ||Math.abs(configuredLat-point.latitude)>0.000001
                    ||Math.abs(configuredLon-point.longitude)>0.000001)return null;
            String text=prefs.getString(prefix+"addr","").replaceFirst("^(中华人民共和国|中国)","");
            Matcher municipality=Pattern.compile("^(北京市|上海市|天津市|重庆市)").matcher(text);
            String city=null,province=null;
            if(municipality.find()) {city=municipality.group(1);province=city;}
            else {
                Matcher match=Pattern.compile("^(.+?(?:省|自治区|特别行政区))(.+?市)").matcher(text);
                if(match.find()){province=match.group(1);city=match.group(2);}
            }
            if(city==null)return null;
            Address result=new Address(Locale.SIMPLIFIED_CHINESE);
            result.setLatitude(point.latitude);result.setLongitude(point.longitude);
            result.setLocality(city);result.setAdminArea(province);result.setCountryName("中国");result.setCountryCode("CN");
            result.setAddressLine(0,text);
            return result;
        }catch(RuntimeException error){return null;}
    }

    private static double[] coordinates(double lat,double lon,String type) {
        if("wgs84".equals(type))return new double[]{lat,lon};
        if(!"gcj02".equals(type) && !"bd09ll".equals(type))return null;
        double[] gcj;
        try {
            Class<?> geo=VirtualCore.get().getContext().getClassLoader().loadClass("io.virtualapp.location.GeoPoint");
            gcj=(double[])geo.getMethod("wgs84ToGcj02",double.class,double.class).invoke(null,lat,lon);
        }catch(ReflectiveOperationException error){return null;}
        if("gcj02".equals(type))return gcj;
        double x=gcj[1],y=gcj[0],pi=Math.PI*3000.0/180.0;
        double z=Math.sqrt(x*x+y*y)+0.00002*Math.sin(y*pi);
        double theta=Math.atan2(y,x)+0.000003*Math.cos(x*pi);
        return new double[]{z*Math.sin(theta)+0.006,z*Math.cos(theta)+0.0065};
    }
}
