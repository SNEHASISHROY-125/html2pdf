class BaseEvents:
    def __init__(self):
        # A list to keep track of any function using @dec
        self.instances = {}
        self.registered_functions = []

    def bind(self, instance): 
        cls = instance.__class__.__name__
        self.instances[cls] = instance
# 
    def __call__(self, *arg):
        # 1. If Python passes a function, we treat it as a decorator setup
        if arg.__len__() >0 and callable(arg[0]):
            self.registered_functions.append(arg[0])
            return arg[0]  # Return the function unmodified

        # 2. If you pass a number/string, we execute the saved functions
        else:
            for func in self.registered_functions:
                parent = func.__qualname__.split(".")[0]
                cls = self.instances[parent]
                func(cls , arg)


on_html_convertion_sucess = BaseEvents()
'''convertion sucess , passes saved pdf ```path```'''
on_html_convertion_error = BaseEvents()
'''convertion error , passes ```error```'''
